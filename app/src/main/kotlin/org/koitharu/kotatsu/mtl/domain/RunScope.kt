package org.koitharu.kotatsu.mtl.domain

import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.Project
import org.koitharu.kotatsu.mtl.model.Scope
import org.koitharu.kotatsu.mtl.model.Stage

/**
 * What a run covers: the pages its scope names and the stages that apply.
 *
 * The editor's Run button, the processing sheet and the view model all asked
 * this question with their own copy of the rule, and they drifted (a text box
 * scope with nothing selected dimmed the sheet but not the button). One place
 * now answers it.
 */
object RunScope {

    fun pages(
        project: Project?,
        page: Page?,
        scope: Scope,
        selectedPages: Set<String> = emptySet(),
        selectedTexts: Set<String> = emptySet(),
    ): List<Page> = when (scope) {
        Scope.PAGE -> listOfNotNull(page)
        // A text box lives on the page in the canvas and has to be selected.
        Scope.SELECTED_TEXT ->
            if (page == null || selectedTexts.isEmpty()) emptyList() else listOf(page)
        Scope.SELECTED_PAGES -> project?.pages.orEmpty().filter { it.id in selectedPages }
        Scope.PROJECT -> project?.pages.orEmpty()
    }

    /**
     * The ticked stages a scope can actually run: detection places boxes, and
     * a text box scope already has its box. Masking stays available — it
     * re-masks just the selected boxes, inside the page's stored mask.
     */
    fun stages(scope: Scope, stages: Set<Stage>): Set<Stage> =
        if (scope == Scope.SELECTED_TEXT) stages - Stage.DETECTION
        else stages

    /** The count the sheet shows and both Run controls dim on. */
    fun pageCount(
        project: Project?,
        page: Page?,
        scope: Scope,
        selectedPages: Set<String> = emptySet(),
        selectedTexts: Set<String> = emptySet(),
    ): Int = pages(project, page, scope, selectedPages, selectedTexts).size
}
