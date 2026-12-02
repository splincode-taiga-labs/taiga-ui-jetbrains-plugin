package org.taigaui.designtokens.mcp

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.taigaui.designtokens.core.jsonStrings
import org.taigaui.designtokens.documentation.TaigaApiMemberKind
import org.taigaui.designtokens.documentation.TaigaApiProperty
import org.taigaui.designtokens.documentation.TaigaDocsSnapshot
import org.taigaui.designtokens.documentation.TaigaResolvedDocumentation
import org.taigaui.designtokens.documentation.find

internal fun bindingComparison(
    resolved: TaigaResolvedDocumentation.Entity,
    snapshot: TaigaDocsSnapshot?,
) = buildJsonObject {
    val local = resolved.subject.localDocumentation
    val documented = snapshot?.find(resolved.subject)
    put("scope", "selected_declaration")
    put(
        "status",
        when {
            !local.angularResolved -> "installed_bindings_unverified"
            documented == null -> "documentation_unavailable"
            else -> "compared"
        },
    )
    put("documentationSectionId", documented?.sectionId)
    if (local.angularResolved && documented != null) {
        put("inputs", compareBindings(documented.inputs, resolved, TaigaApiMemberKind.INPUT))
        put("outputs", compareBindings(documented.outputs, resolved, TaigaApiMemberKind.OUTPUT))
    }
}

private fun compareBindings(
    documented: List<TaigaApiProperty>,
    resolved: TaigaResolvedDocumentation.Entity,
    kind: TaigaApiMemberKind,
) = buildJsonObject {
    val published = documented.map(TaigaApiProperty::name).toSet()
    val installed =
        resolved.subject.localDocumentation.members
            .filter { it.kind == kind }
            .map { it.name }
            .toSet()
    val documentedOnly = (published - installed).sorted()
    put("documentedOnly", documentedOnly.jsonStrings())
    put("installedOnly", (installed - published).sorted().jsonStrings())
    put("shared", (published intersect installed).sorted().jsonStrings())
    put(
        "otherReceivers",
        buildJsonObject {
            documentedOnly.forEach { name ->
                val owners =
                    resolved.contextSubjects
                        .filter { subject ->
                            subject.localDocumentation.angularResolved &&
                                subject.localDocumentation.members.any { it.kind == kind && it.name == name }
                        }.map { it.presentationName }
                        .distinct()
                        .sorted()
                if (owners.isNotEmpty()) {
                    put(name, owners.jsonStrings())
                }
            }
        },
    )
}
