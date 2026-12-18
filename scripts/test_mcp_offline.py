import importlib.util
import io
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
