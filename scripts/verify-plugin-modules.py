"""Verify the shipped plugin has a technology-independent base and optional IDE/MCP modules."""
import io
import sys
import zipfile
from pathlib import Path
from xml.etree import ElementTree

BASE = "org.taigaui.designtokens.base"
IDE = "org.taigaui.designtokens.ide"
MCP = "org.taigaui.designtokens.mcp"
PACKAGE = "org/taigaui/designtokens/"


def verify(distribution: Path) -> None:
    descriptors = {}
    base_references = set()
    with zipfile.ZipFile(distribution) as archive:
        for entry in archive.namelist():
            if "/lib/" not in entry or not entry.endswith(".jar"):
                continue
            with zipfile.ZipFile(io.BytesIO(archive.read(entry))) as jar:
                names = set(jar.namelist())
                for descriptor in ("META-INF/plugin.xml", BASE + ".xml", IDE + ".xml", MCP + ".xml"):
                    if descriptor in names:
                        assert descriptor not in descriptors, f"Duplicate descriptor: {descriptor}"
                        descriptors[descriptor] = (entry, names, ElementTree.fromstring(jar.read(descriptor)))
                        if descriptor == BASE + ".xml":
                            forbidden = (
                                b"com/intellij/lang/javascript/",
                                b"org/angular2/",
                                b"com/intellij/psi/css/",
                                b"com/intellij/mcpserver/",
                            )
                            for name in names:
                                if name.endswith(".class") and name.startswith(PACKAGE):
                                    bytecode = jar.read(name)
                                    if any(prefix in bytecode for prefix in forbidden):
                                        base_references.add(name)

    root_entry, root_names, root = descriptors["META-INF/plugin.xml"]
    base_entry, base_names, base = descriptors[BASE + ".xml"]
    ide_entry, ide_names, ide = descriptors[IDE + ".xml"]
    mcp_entry, mcp_names, mcp = descriptors[MCP + ".xml"]
    assert "/lib/modules/" not in root_entry
    for module, entry in ((BASE, base_entry), (IDE, ide_entry), (MCP, mcp_entry)):
        expected = f"{root_entry.rsplit('/', 1)[0]}/modules/{module}.jar"
        assert entry == expected, f"Expected {expected}, found {entry}"
    assert len({root_entry, base_entry, ide_entry, mcp_entry}) == 4
    assert root.findtext("id") == "org.taigaui.designtokens"
    assert root.find("depends") is None
    assert root.find("extensions") is None
    assert {node.get("name"): node.get("loading") for node in root.findall("content/module")} == {
        BASE: "required",
        IDE: "optional",
        MCP: "optional",
    }
    assert base.find("dependencies") is None
    assert not base_references, f"Technology references in base classes: {base_references}"
    assert ide.find(f"dependencies/module[@name='{BASE}']") is not None
    assert mcp.find(f"dependencies/module[@name='{BASE}']") is not None
    for module in (
        "intellij.javascript.psi.impl",
        "intellij.javascript.backend",
        "intellij.javascript.codeinsight",
        "intellij.css",
    ):
        assert ide.find(f"dependencies/module[@name='{module}']") is not None, f"Missing IDE dependency: {module}"
    assert ide.find("dependencies/plugin[@id='com.intellij.mcpServer']") is None
    assert mcp.find(f"dependencies/module[@name='{IDE}']") is not None
    assert mcp.find("dependencies/plugin[@id='com.intellij.mcpServer']") is not None
    provider = PACKAGE + "mcp/TaigaMcpToolsProvider.class"
    status = PACKAGE + "mcp/TaigaMcpServerStatus.class"
    assert provider in mcp_names and provider not in ide_names and provider not in root_names
    worker = PACKAGE + "mcp/TaigaEelTemplateWorkerKt.class"
    assert worker in ide_names and worker not in mcp_names and worker not in root_names
    assert status in ide_names and status not in mcp_names and status not in root_names
    assert not any(name.startswith(PACKAGE) and name.endswith(".class") for name in root_names)
    classes = [{name for name in names if name.endswith(".class")} for names in (base_names, ide_names, mcp_names)]
    assert not any(left & right for index, left in enumerate(classes) for right in classes[index + 1 :])
    assert PACKAGE + "units/RemInlayHintsProvider.class" in base_names
    assert PACKAGE + "events/HtmlEventPluginCompletionContributor.class" in base_names
    assert "angular-adapter/worker.mjs" in base_names
    assert "angular-adapter/worker.mjs" not in ide_names
    assert "messages/TaigaDesignTokensBundle.properties" in base_names
    print(f"Verified Plugin Model v2 module layout: {distribution}")


if __name__ == "__main__":
    distributions = [Path(arg) for arg in sys.argv[1:]]
    if not distributions:
        raise SystemExit("Pass at least one built plugin ZIP.")
    for distribution in distributions:
        verify(distribution)
