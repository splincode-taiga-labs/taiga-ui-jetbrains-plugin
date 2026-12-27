"""Verify the shipped plugin has separate required IDE and optional MCP content modules."""
import io
import sys
import zipfile
from pathlib import Path
from xml.etree import ElementTree

IDE = "org.taigaui.designtokens.ide"
MCP = "org.taigaui.designtokens.mcp"
PACKAGE = "org/taigaui/designtokens/"


def verify(distribution: Path) -> None:
    descriptors = {}
    with zipfile.ZipFile(distribution) as archive:
        for entry in archive.namelist():
            if "/lib/" not in entry or not entry.endswith(".jar"):
                continue
            with zipfile.ZipFile(io.BytesIO(archive.read(entry))) as jar:
                names = set(jar.namelist())
                for descriptor in ("META-INF/plugin.xml", IDE + ".xml", MCP + ".xml"):
                    if descriptor in names:
                        assert descriptor not in descriptors, f"Duplicate descriptor: {descriptor}"
                        descriptors[descriptor] = (entry, names, ElementTree.fromstring(jar.read(descriptor)))

    root_entry, root_names, root = descriptors["META-INF/plugin.xml"]
    ide_entry, ide_names, ide = descriptors[IDE + ".xml"]
    mcp_entry, mcp_names, mcp = descriptors[MCP + ".xml"]
    assert "/lib/modules/" not in root_entry
    assert "/lib/modules/" in ide_entry and "/lib/modules/" in mcp_entry
    assert len({root_entry, ide_entry, mcp_entry}) == 3
    assert root.findtext("id") == "org.taigaui.designtokens"
    assert root.find("depends") is None
    assert root.find("extensions") is None
    assert {node.get("name"): node.get("loading") for node in root.findall("content/module")} == {
        IDE: "required",
        MCP: "optional",
    }
    assert ide.find("dependencies/plugin[@id='com.intellij.mcpServer']") is None
    assert mcp.find(f"dependencies/module[@name='{IDE}']") is not None
    assert mcp.find("dependencies/plugin[@id='com.intellij.mcpServer']") is not None
    provider = PACKAGE + "mcp/TaigaMcpToolsProvider.class"
    status = PACKAGE + "mcp/TaigaMcpServerStatus.class"
    assert provider in mcp_names and provider not in ide_names and provider not in root_names
    assert status in ide_names and status not in mcp_names and status not in root_names
    assert not any(name.startswith(PACKAGE) and name.endswith(".class") for name in root_names)
    assert not {name for name in ide_names & mcp_names if name.endswith(".class")}
    print(f"Verified Plugin Model v2 module layout: {distribution}")


if __name__ == "__main__":
    distributions = [Path(arg) for arg in sys.argv[1:]]
    if not distributions:
        raise SystemExit("Pass at least one built plugin ZIP.")
    for distribution in distributions:
        verify(distribution)
