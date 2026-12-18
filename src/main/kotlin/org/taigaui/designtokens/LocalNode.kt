package org.taigaui.designtokens

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterManager
import com.intellij.javascript.nodejs.interpreter.local.NodeJsLocalInterpreter
import com.intellij.openapi.project.Project
import java.io.File

internal fun requireLocalNode(project: Project): File =
    localNode(project) ?: error("Select a local Node.js runtime in WebStorm or add Node.js to its PATH.")

internal fun localNode(project: Project): File? {
    check(isProjectTrusted(project)) { "Select a trusted project to run Node.js." }
    val configured = NodeJsInterpreterManager.getInstance(project).getInterpreter(false) as? NodeJsLocalInterpreter

    return configured?.interpreterSystemDependentPath?.let(::File)?.takeIf(File::isFile)
        ?: PathEnvironmentVariableUtil.findExecutableInPathOnAnyOS("node")
}
