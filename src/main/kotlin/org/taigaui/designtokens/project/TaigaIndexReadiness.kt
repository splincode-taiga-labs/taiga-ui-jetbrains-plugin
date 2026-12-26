package org.taigaui.designtokens.project

import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project

internal fun Project.requireTaigaIndexes() {
    check(!DumbService.isDumb(this)) {
        "Project indexes are not available. Enable code intelligence or retry when indexes are ready."
    }
}
