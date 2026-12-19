import importlib.util
import io
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("offline", Path(__file__).with_name("run-mcp-offline.py"))
offline = importlib.util.module_from_spec(spec)
spec.loader.exec_module(offline)


class OfflineRunnerTest(unittest.TestCase):
    def test_counts_failed_non_loopback_connects(self):
        trace = io.StringIO(
            '123 connect(9, {sa_family=AF_INET, sin_port=htons(443), sin_addr=inet_addr("192.0.2.1")}, 16) = -1 ENETUNREACH\n'
            '124 connect(8, {sa_family=AF_INET, sin_port=htons(443), sin_addr=inet_addr("192.0.2.1")}, 16) = -1 EINPROGRESS\n'
            '125 connect(7, {sa_family=AF_INET6, sin6_port=htons(443), inet_pton(AF_INET6, "2001:db8::1", &sin6_addr)}, 28) = -1 ENETUNREACH\n'
        )
        self.assertEqual(offline.external_connections(trace), {"192.0.2.1": 2, "2001:db8::1": 1})

    def test_ignores_loopback_and_non_ip_connects(self):
        trace = io.StringIO(
            '123 connect(9, {sa_family=AF_INET, sin_addr=inet_addr("127.0.0.2")}, 16) = 0\n'
            '124 connect(8, {sa_family=AF_INET6, inet_pton(AF_INET6, "::1", &sin6_addr)}, 28) = 0\n'
            '125 connect(7, {sa_family=AF_INET6, inet_pton(AF_INET6, "::ffff:127.0.0.1", &sin6_addr)}, 28) = 0\n'
            '126 connect(6, {sa_family=AF_UNIX, sun_path="/tmp/socket"}, 16) = 0\n'
            '127 <... connect resumed>) = 0\n'
        )
        self.assertEqual(offline.external_connections(trace), {})

    def test_ipv4_mapped_external_address(self):
        trace = ['connect(7, {sa_family=AF_INET6, inet_pton(AF_INET6, "::ffff:192.0.2.1", &sin6_addr)}, 28) = -1 ENETUNREACH']
        self.assertEqual(offline.external_connections(trace), {"192.0.2.1": 1})

    def test_undecodable_ip_connect_fails(self):
        with self.assertRaisesRegex(ValueError, "Cannot decode"):
            offline.external_connections(["connect(7, {sa_family=AF_INET, ...}, 16) = -1 ENETUNREACH"])

    def test_successful_smoke_requires_trace_positive_control(self):
        for lines in ([], ["unrelated"], ['connect(3, {sa_family=AF_INET, sin_addr=inet_addr("192.0.2.1")}, 16)']):
            with self.assertRaisesRegex(ValueError, "unverified"):
                offline.external_connections(lines, require_loopback=True)
        trace = ['connect(3, {sa_family=AF_INET, sin_addr=inet_addr("127.0.0.1")}, 16)']
        self.assertEqual(offline.external_connections(trace, require_loopback=True), {})

    def test_unrelated_local_services_do_not_prove_endpoint_visibility(self):
        ipv4 = 'connect(3, {sa_family=AF_INET, sin_port=htons(8080), sin_addr=inet_addr("127.0.0.1")}, 16)'
        ipv6 = 'connect(4, {sa_family=AF_INET6, sin6_port=htons(64321), inet_pton(AF_INET6, "::1", &addr)}, 28)'
        for port, line in [(8080, ipv4), (64321, ipv6)]:
            self.assertEqual(offline.external_connections([line], require_loopback=True, expected_port=port), {})
        with self.assertRaisesRegex(ValueError, "unverified"):
            offline.external_connections([ipv4, ipv6], require_loopback=True, expected_port=8081)

    def test_counts_addressed_udp_sends_without_counting_connected_sends_twice(self):
        ipv4 = '{sa_family=AF_INET, sin_port=htons(53), sin_addr=inet_addr("192.0.2.1")}'
        ipv6 = '{sa_family=AF_INET6, sin6_port=htons(53), inet_pton(AF_INET6, "2001:db8::1", &sin6_addr)}'
        loopback = '{sa_family=AF_INET, sin_port=htons(64321), sin_addr=inet_addr("127.0.0.1")}'
        trace = [
            f'100 connect(7, {loopback}, 16) = 0',
            f'101 sendto(8, ""..., 30, 0, {ipv4}, 16) = -1 ENETUNREACH',
            f'102 sendmsg(8, {{msg_name={ipv6}, msg_namelen=28, msg_iov=[]}}, 0) = -1 ENETUNREACH',
            f'103 sendmmsg(8, [{{msg_hdr={{msg_name={ipv4}}}}}, {{msg_hdr={{msg_name={ipv6}}}}}], 2, 0) = -1 ENETUNREACH',
            '101 sendto(8, ""..., 30, 0, NULL, 0) = 30',
            '102 sendmsg(8, {msg_name=NULL, msg_iov=[]}, 0) = 30',
            f'103 sendto(8, ""..., 30, 0, {loopback}, 16) = 30',
        ]
        self.assertEqual(
            offline.external_attempts(trace, require_loopback=True, expected_port=64321),
            ({}, {"192.0.2.1": 2, "2001:db8::1": 2}),
        )

    def test_addressed_loopback_send_does_not_replace_mcp_connect_positive_control(self):
        trace = ['sendto(8, ""..., 30, 0, {sa_family=AF_INET, sin_port=htons(64321), sin_addr=inet_addr("127.0.0.1")}, 16) = 30']
        with self.assertRaisesRegex(ValueError, "unverified"):
            offline.external_attempts(trace, require_loopback=True, expected_port=64321)

    def test_fails_if_any_ip_destination_in_batched_send_cannot_be_decoded(self):
        trace = ['sendmmsg(8, [{msg_hdr={msg_name={sa_family=AF_INET, sin_addr=inet_addr("192.0.2.1")}}}, {msg_hdr={msg_name={sa_family=AF_INET6, ...}}}], 2, 0) = 2']
        with self.assertRaisesRegex(ValueError, "Cannot decode"):
            offline.external_attempts(trace)

    def test_runner_reports_addressed_send_evidence_separately(self):
        with tempfile.TemporaryDirectory() as directory:
            report_dir = Path(directory)
            (report_dir / "connect.trace").write_text(
                '100 connect(7, {sa_family=AF_INET, sin_port=htons(64321), sin_addr=inet_addr("127.0.0.1")}, 16) = 0\n'
                '101 sendto(8, ""..., 30, 0, {sa_family=AF_INET, sin_addr=inet_addr("192.0.2.1")}, 16) = -1 ENETUNREACH\n',
                encoding="utf-8",
            )
            with patch.object(offline, "verify_isolation"), patch.object(offline.subprocess, "run") as run:
                run.return_value.returncode = 0
                self.assertEqual(offline.inside(report_dir, ["http://localhost:64321/sse"]), 0)
                command = run.call_args.args[0]
                self.assertIn("trace=connect,sendto,sendmsg,sendmmsg", command)
                self.assertEqual(command[command.index("-s") + 1], "0")
            report = json.loads((report_dir / "network.json").read_text(encoding="utf-8"))
            self.assertEqual(report["externalIpConnectAttempts"], 0)
            self.assertEqual(report["externalIpSendAttempts"], 1)
            self.assertEqual(report["sendDestinations"], {"192.0.2.1": 1})
            self.assertEqual(report["attribution"], "unclassified")

    def test_namespace_command(self):
        command = offline.namespace_command(Path("/tmp/report"), ["http://localhost:64321/sse", "--read-only"])
        self.assertEqual(command[:5], ["unshare", "--user", "--map-current-user", "--net", "--"])
        self.assertEqual(command[-4:], ["--inside", "/tmp/report", "http://localhost:64321/sse", "--read-only"])

    def test_verifies_loopback_only(self):
        with patch.object(offline.subprocess, "run"), patch.object(
            offline.subprocess, "check_output",
            side_effect=['[{"ifname":"lo","flags":["UP"]}]', "[]", "[]"],
        ):
            offline.verify_isolation()

    def test_refuses_extra_interface(self):
        with patch.object(offline.subprocess, "run"), patch.object(
            offline.subprocess, "check_output",
            return_value='[{"ifname":"lo","flags":["UP"]},{"ifname":"eth0","flags":["UP"]}]',
        ):
            with self.assertRaisesRegex(ValueError, "loopback-only"):
                offline.verify_isolation()

    def test_refuses_default_route(self):
        with patch.object(offline.subprocess, "run"), patch.object(
            offline.subprocess, "check_output",
            side_effect=['[{"ifname":"lo","flags":["UP"]}]', '[{"dst":"default"}]'],
        ):
            with self.assertRaisesRegex(ValueError, "default route"):
                offline.verify_isolation()


if __name__ == "__main__":
    unittest.main()
