package org.taigaui.designtokens.mcp

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.taigaui.designtokens.core.jsonStrings
import org.taigaui.designtokens.documentation.TaigaApiMemberKind
import org.taigaui.designtokens.documentation.TaigaApiProperty
import org.taigaui.designtokens.documentation.TaigaDocKind
import org.taigaui.designtokens.documentation.TaigaDocsIndex
import org.taigaui.designtokens.documentation.TaigaDocsSnapshot
import org.taigaui.designtokens.documentation.TaigaDocsSources
import org.taigaui.designtokens.documentation.TaigaDocumentationRequest
import org.taigaui.designtokens.documentation.TaigaDocumentationSource
import org.taigaui.designtokens.documentation.TaigaDocumentationSubject
import org.taigaui.designtokens.documentation.TaigaEntityDoc
import org.taigaui.designtokens.documentation.TaigaLocalApiMember
import org.taigaui.designtokens.documentation.TaigaLocalDocumentation
import org.taigaui.designtokens.documentation.TaigaResolvedDocumentation
import org.taigaui.designtokens.documentation.TaigaUiProjectContext
import org.taigaui.designtokens.documentation.resolveDocumentation
import java.nio.file.Path

class TaigaBindingComparisonTest {
    @Test
    fun `installed declaration wins and another directive can receive documented only binding`() {
        val button = subject("TuiButton", listOf("size", "iconStart"))
        val loader = subject("TuiLoader", listOf("loading"))
        val snapshot = snapshot()
        val resolved = resolve(button, snapshot, listOf(button, loader))
        val response = resolvedApi(resolved)
        val comparison = bindingComparison(resolved, snapshot)

        assertEquals("true", response["installedBindings"]?.jsonPrimitive?.content)
        assertEquals(listOf("size", "iconStart"), resolved.entity.inputs.map(TaigaApiProperty::name))
        assertEquals("compared", comparison["status"]?.jsonPrimitive?.content)
        assertEquals("selected_declaration", comparison["scope"]?.jsonPrimitive?.content)
        val inputs = requireNotNull(comparison["inputs"]).jsonObject
        assertEquals(listOf("loading").jsonStrings(), inputs["documentedOnly"])
        assertEquals(listOf("iconStart").jsonStrings(), inputs["installedOnly"])
        assertEquals(listOf("size").jsonStrings(), inputs["shared"])
        assertEquals(listOf("TuiLoader").jsonStrings(), inputs["otherReceivers"]?.jsonObject?.get("loading"))
    }

    @Test
    fun `missing installed metadata does not claim differences`() {
        val snapshot = snapshot()
        val unresolved = subject("TuiButton", emptyList()).copy(localDocumentation = TaigaLocalDocumentation())
        val comparison = bindingComparison(resolve(unresolved, snapshot), snapshot)

        assertEquals("installed_bindings_unverified", comparison["status"]?.jsonPrimitive?.content)
        assertFalse(comparison.containsKey("inputs"))
    }

    @Test
    fun `installed only API remains usable when documentation is unavailable`() {
        val button = subject("TuiButton", listOf("size"))
        val comparison = bindingComparison(resolve(button, null), null)

        assertEquals("documentation_unavailable", comparison["status"]?.jsonPrimitive?.content)
        assertFalse(comparison.containsKey("inputs"))
    }

    private fun resolve(
        subject: TaigaDocumentationSubject,
        snapshot: TaigaDocsSnapshot?,
        context: List<TaigaDocumentationSubject> = emptyList(),
    ): TaigaResolvedDocumentation.Entity =
        resolveDocumentation(
            TaigaDocumentationRequest.Entity(listOf(subject), 0, 1, contextSubjects = context),
            snapshot,
        ) as TaigaResolvedDocumentation.Entity

    private fun subject(
        symbol: String,
        inputs: List<String>,
    ): TaigaDocumentationSubject {
        val owner = TaigaDocumentationSubject(null, symbol, "@taiga-ui/core")

        return owner.copy(
            localDocumentation =
                TaigaLocalDocumentation(
                    source = TaigaDocumentationSource(Path.of("fixture.d.ts"), 0),
                    angularResolved = true,
                    kind = TaigaDocKind.DIRECTIVE,
                    members = inputs.map { TaigaLocalApiMember(it, TaigaApiMemberKind.INPUT, "string", owner) },
                ),
        )
    }

    private fun snapshot(): TaigaDocsSnapshot {
        val source = requireNotNull(TaigaDocsSources.forMajor(4))
        val entry =
            TaigaEntityDoc(
                sectionId = "components/button",
                title = "Button",
                packageNames = setOf("@taiga-ui/core"),
                kind = TaigaDocKind.COMPONENT,
                version = null,
                description = null,
                publicSymbols = setOf("TuiButton"),
                selectors = setOf("tuiButton"),
                inputs = listOf("size", "loading").map { TaigaApiProperty(it, "[$it]", "string", null) },
                outputs = emptyList(),
                example = null,
                documentationUri = source.documentationUri("components/button"),
            )

        return TaigaDocsSnapshot(
            TaigaUiProjectContext(
                version = "4.69.0",
                majorVersion = 4,
                versionSourcePackage = "@taiga-ui/core",
                installedPackages = setOf("@taiga-ui/core"),
                packageScopeIdentity = "fixture",
            ),
            TaigaDocsIndex(source, listOf(entry)),
        )
    }
}
