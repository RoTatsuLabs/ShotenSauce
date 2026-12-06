package org.koitharu.kotatsu.mtl.export

import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.Project

/** Turns an export scope plus the current selection into pages. Pure, testable. */
object ExportSelection {

    fun pages(
        project: Project,
        active: Page?,
        selected: Set<String>,
        scope: ExportScope,
    ): List<Page> = when (scope) {
        ExportScope.CURRENT_PAGE -> listOfNotNull(active)
        ExportScope.SELECTED_PAGES -> project.pages.filter { it.id in selected }
        ExportScope.ALL_PAGES -> project.pages
    }

    /** True when [scope] has anything to export right now. */
    fun available(project: Project?, active: Page?, selected: Set<String>, scope: ExportScope): Boolean =
        project != null && pages(project, active, selected, scope).isNotEmpty()
}
