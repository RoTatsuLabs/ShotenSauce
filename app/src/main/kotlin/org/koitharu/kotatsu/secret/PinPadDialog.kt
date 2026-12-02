package org.koitharu.kotatsu.secret

import android.view.WindowManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.dialog.DialogButtonSpec
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveButtonGrid
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveDialogCard
import org.koitharu.kotatsu.core.ui.dialog.showComposeDialog

private const val PAD_MAX_LENGTH = 16

/** The PIN keypad, in the same card as the app's other popups. The PIN never goes through the system keyboard. */
/** [onFingerprint], when given, adds a key that closes the keypad and hands over to the fingerprint prompt. */
fun showPinPad(
	activity: FragmentActivity,
	titleRes: Int,
	onFingerprint: (() -> Unit)? = null,
	onResult: (String) -> Unit,
) {
	showComposeDialog(activity) { dismiss ->
		PinPadContent(
			title = stringResource(titleRes),
			onCancel = dismiss,
			onFingerprint = onFingerprint?.let { action ->
				{
					dismiss()
					action()
				}
			},
			onSubmit = { pin ->
				dismiss()
				onResult(pin)
			},
		)
	}.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinPadContent(
	title: String,
	onCancel: () -> Unit,
	onFingerprint: (() -> Unit)?,
	onSubmit: (String) -> Unit,
) {
	val digits = remember { mutableStateListOf<Int>() }
	val haptic = LocalHapticFeedback.current
	ExpressiveDialogCard(
		icon = painterResource(R.drawable.ic_shield),
		title = title,
		footer = {
			ExpressiveButtonGrid(
				buttons = listOf(
					DialogButtonSpec(
						label = stringResource(android.R.string.ok),
						icon = painterResource(R.drawable.ic_check),
						primary = true,
						enabled = digits.isNotEmpty(),
						onClick = {
							val pin = digits.joinToString("")
							digits.clear()
							onSubmit(pin)
						},
					),
					DialogButtonSpec(
						label = stringResource(android.R.string.cancel),
						icon = painterResource(R.drawable.ic_close),
						primary = false,
						onClick = {
							digits.clear()
							onCancel()
						},
					),
				),
			)
		},
	) {
		// The PIN length is open (4 to 16), so no empty slots: a hint while empty, one dot per digit typed
		val dot = if (digits.size > 10) 9.dp else 14.dp
		val gap = if (digits.size > 10) 6.dp else 12.dp
		Box(
			modifier = Modifier.fillMaxWidth().height(24.dp).padding(bottom = 0.dp),
			contentAlignment = Alignment.Center,
		) {
			if (digits.isEmpty()) {
				Text(
					text = stringResource(R.string.secret_pin_hint),
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			} else {
				Row(
					horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
					verticalAlignment = Alignment.CenterVertically,
				) {
					repeat(digits.size) {
						Box(Modifier.size(dot).background(MaterialTheme.colorScheme.primary, CircleShape))
					}
				}
			}
		}
		Spacer(Modifier.height(16.dp))
		Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
			listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9)).forEach { row ->
				Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					row.forEach { d ->
						PadKey(Modifier.weight(1f), onClick = { if (digits.size < PAD_MAX_LENGTH) digits.add(d) }) {
							Text(d.toString(), style = MaterialTheme.typography.headlineSmall)
						}
					}
				}
			}
			Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				if (onFingerprint != null) {
					PadKey(Modifier.weight(1f), onClick = onFingerprint) {
						Icon(painterResource(R.drawable.ic_fingerprint), contentDescription = null)
					}
				} else {
					Box(Modifier.weight(1f))
				}
				PadKey(Modifier.weight(1f), onClick = { if (digits.size < PAD_MAX_LENGTH) digits.add(0) }) {
					Text("0", style = MaterialTheme.typography.headlineSmall)
				}
				PadKey(
					modifier = Modifier.weight(1f),
					onClick = { if (digits.isNotEmpty()) digits.removeAt(digits.lastIndex) },
					onLongClick = {
						haptic.performHapticFeedback(HapticFeedbackType.LongPress)
						digits.clear()
					},
				) {
					Icon(painterResource(R.drawable.ic_backspace), contentDescription = null)
				}
			}
		}
	}
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PadKey(
	modifier: Modifier,
	onClick: () -> Unit,
	onLongClick: (() -> Unit)? = null,
	content: @Composable () -> Unit,
) {
	Surface(
		shape = RoundedCornerShape(28.dp),
		color = MaterialTheme.colorScheme.surfaceContainerHighest,
		contentColor = MaterialTheme.colorScheme.onSurface,
		modifier = modifier.height(56.dp),
	) {
		Box(
			modifier = Modifier
				.fillMaxWidth()
				.height(56.dp)
				.combinedClickable(onClick = onClick, onLongClick = onLongClick),
			contentAlignment = Alignment.Center,
		) {
			content()
		}
	}
}
