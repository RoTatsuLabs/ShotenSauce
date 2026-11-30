package org.koitharu.kotatsu.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.scrobbling.common.domain.TrackerPriority
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.ui.ScrobblerAuthHelper
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.compose.SettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.groupItemShape
import org.koitharu.kotatsu.settings.compose.rememberStringPref
import org.koitharu.kotatsu.settings.reader.DragHandle
import org.koitharu.kotatsu.settings.reader.rememberReorderSlide
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * Full screen order of the trackers the user is signed in to: the one on top wins when they
 * disagree. Rows are reordered by dragging their handle and each move is saved at once.
 */
@AndroidEntryPoint
class TrackerPrioritySettingsFragment : BaseComposeSettingsFragment(R.string.tracker_priority) {

	@Inject
	lateinit var scrobblerAuthHelper: ScrobblerAuthHelper

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				val tracked = remember { ScrobblerService.values().filter { scrobblerAuthHelper.isAuthorized(it) }.toSet() }
				TrackerPriorityScreen(tracked)
			}
		}
	}
}

@Composable
private fun TrackerPriorityScreen(tracked: Set<ScrobblerService>) {
	var value by rememberStringPref(AppSettings.KEY_TRACKER_PRIORITY, TrackerPriority.DEFAULT_STRING)
	val full = TrackerPriority.parse(value)
	val order = full.filter { it in tracked }
	val haptic = rememberHapticEffect()
	val gap = with(LocalDensity.current) { GROUP_GAP.toPx() }
	val elevation = with(LocalDensity.current) { DRAG_ELEVATION.toPx() }
	var rowPitch by remember { mutableFloatStateOf(0f) }
	var dragIndex by remember { mutableIntStateOf(-1) }
	var dragOffset by remember { mutableFloatStateOf(0f) }

	// The signed-out trackers keep their slots, so signing in to one later finds it where it was
	val save: (List<ScrobblerService>) -> Unit = { visible ->
		val result = full.toMutableList()
		val slots = full.indices.filter { full[it] in tracked }
		slots.zip(visible).forEach { (slot, service) -> result[slot] = service }
		value = TrackerPriority.serialize(result)
	}

	val onDrag: (Float) -> Unit = { dy ->
		dragOffset += dy
		if (rowPitch > 0f && dragIndex >= 0) {
			val target = (dragIndex + (dragOffset / rowPitch).roundToInt()).coerceIn(0, order.lastIndex)
			if (target != dragIndex) {
				save(order.toMutableList().apply { add(target, removeAt(dragIndex)) })
				dragOffset -= (target - dragIndex) * rowPitch
				dragIndex = target
				haptic(HapticEffect.LIGHT_TICK)
			}
		}
	}

	SettingsScaffold {
		item {
			Text(
				text = stringResource(R.string.tracker_priority_message),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
			)
		}
		item {
			Column {
				order.forEachIndexed { index, service ->
					key(service) {
						val isDragging = index == dragIndex
						val slide = rememberReorderSlide(index, rowPitch, isDragging)
						SettingsItem(
							title = stringResource(service.titleResId),
							subtitle = "#${index + 1}",
							icon = service.iconResId,
							tintIcon = !service.isBitmapIcon,
							shape = groupItemShape(index, order.size),
							modifier = Modifier
								.zIndex(if (isDragging) 1f else 0f)
								.graphicsLayer {
									translationY = if (isDragging) dragOffset else slide.floatValue
									shadowElevation = if (isDragging) elevation else 0f
								}
								.onSizeChanged { rowPitch = it.height + gap },
							trailing = {
								DragHandle(
									onDragStart = {
										dragIndex = index
										dragOffset = 0f
										haptic(HapticEffect.GESTURE_START)
									},
									onDrag = onDrag,
									onDragEnd = {
										dragIndex = -1
										dragOffset = 0f
										haptic(HapticEffect.GESTURE_END)
									},
								)
							},
						)
					}
					if (index < order.lastIndex) Spacer(Modifier.height(GROUP_GAP))
				}
			}
		}
	}
}

private val GROUP_GAP = 2.dp
private val DRAG_ELEVATION = 8.dp
