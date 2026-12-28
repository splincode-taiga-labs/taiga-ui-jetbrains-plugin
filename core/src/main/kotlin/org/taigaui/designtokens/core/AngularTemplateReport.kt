package org.taigaui.designtokens.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

internal fun JsonObject.isTemplateReport(): Boolean {
    val findings = get("findings") as? JsonArray
    val skipped = get("skipped") as? JsonArray
    if (findings == null || skipped == null) return false
    val partial = skipped.isNotEmpty()
    val minimum = if (partial) 0 else 1
    val status =
        when {
            partial -> "incomplete"
            findings.isNotEmpty() -> "findings"
            else -> "clean"
        }
    return (unsignedInt("analyzed") ?: -1) >= minimum &&
        get("schemaVersion") == JsonPrimitive(1) &&
        get("status") == JsonPrimitive(status) &&
        get("partial") == JsonPrimitive(partial) &&
        findings.all { it.isTemplateFinding(partial) } &&
        skipped.all(JsonElement::isTemplateGap) &&
        validIntegrations()
}

private fun JsonElement.isTemplateFinding(partial: Boolean): Boolean {
    val finding = this as? JsonObject ?: return false
    return finding.hasStrings("file", "id", "message") &&
        finding.hasRange() &&
        finding["contract"] is JsonObject &&
        finding.validEdit(partial)
}

private fun JsonObject.validEdit(partial: Boolean): Boolean {
    if ("edit" !in this) return true
    val edit = get("edit") as? JsonObject
    return !partial &&
        edit != null &&
        edit.hasStrings("insert", "hash") &&
        (edit.unsignedInt("offset") ?: -1) in 0..(unsignedInt("end") ?: -1)
}

private fun JsonElement.isTemplateGap(): Boolean {
    val gap = this as? JsonObject ?: return false
    return gap.hasStrings("file", "reason") &&
        listOf("message", "specifier", "symbol", "verification", "version").all { it !in gap || gap.hasStrings(it) } &&
        (("start" !in gap && "end" !in gap) || gap.hasRange())
}

private fun JsonObject.validIntegrations(): Boolean {
    if ("integrations" !in this) return true
    val integrations = get("integrations") as? JsonObject
    return integrations != null &&
        listOf("webmcp", "playwright").all { key ->
            val value = integrations[key]
            value == null || value == JsonNull || (value is JsonPrimitive && value.isString)
        }
}

private fun JsonObject.hasStrings(vararg names: String): Boolean =
    names.all { (get(it) as? JsonPrimitive)?.isString == true }

private fun JsonObject.unsignedInt(name: String): Int? =
    (get(name) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it >= 0 }

private fun JsonObject.hasRange(): Boolean {
    val start = unsignedInt("start") ?: -1
    val end = unsignedInt("end") ?: -1
    return start >= 0 && start < end
}
