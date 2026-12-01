package org.koitharu.kotatsu.secret

import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.koitharu.kotatsu.R

/** Asks for the PIN or fingerprint before the secret space opens; the first use sets the PIN up. */
object SecretGate {

	private const val MIN_PIN_LENGTH = 4
	private const val MAX_PIN_LENGTH = 16
	private const val MIN_PASSWORD_LENGTH = 6
	private const val MIN_CODE_LENGTH = 6

	fun open(activity: FragmentActivity) {
		when {
			!SecretSpace.hasPin -> askNewPin(activity)
			SecretSpace.isBiometricEnabled && canUseBiometric(activity) -> askBiometric(activity)
			else -> askPin(activity)
		}
	}

	private fun askPin(activity: FragmentActivity) {
		if (rejectIfLocked(activity)) return
		showPinDialog(activity, R.string.secret_enter_pin) { pin ->
			when (SecretSpace.checkPin(pin, allowDuress = true)) {
				SecretSpace.PinResult.OK -> proceed(activity)
				SecretSpace.PinResult.DURESS -> SecretSpace.enterDecoy(activity)
				SecretSpace.PinResult.LOCKED -> rejectIfLocked(activity)
				SecretSpace.PinResult.WRONG -> toastWrong(activity)
			}
		}
	}

	/** Shows the wrong tries made since the log was cleared, if there are any, then opens the space. */
	private fun proceed(activity: FragmentActivity) {
		val log = SecretSpace.intrusionLog
		if (log.isEmpty()) {
			SecretSpace.enter(activity)
			return
		}
		MaterialAlertDialogBuilder(activity)
			.setTitle(R.string.secret_log_title)
			.setMessage(logText(activity, log))
			.setCancelable(false)
			.setPositiveButton(R.string.secret_log_continue) { _, _ -> SecretSpace.enter(activity) }
			.setNeutralButton(R.string.secret_log_clear) { _, _ ->
				SecretSpace.clearIntrusionLog()
				SecretSpace.enter(activity)
			}
			.show()
	}

	/** Lists the recorded wrong tries, with a way to clear them. */
	fun showLog(activity: FragmentActivity, onCleared: () -> Unit) {
		val log = SecretSpace.intrusionLog
		val builder = MaterialAlertDialogBuilder(activity)
			.setTitle(R.string.secret_log_title)
			.setPositiveButton(android.R.string.ok, null)
		if (log.isEmpty()) {
			builder.setMessage(R.string.secret_log_none)
		} else {
			builder.setMessage(logText(activity, log))
				.setNeutralButton(R.string.secret_log_clear) { _, _ ->
					SecretSpace.clearIntrusionLog()
					onCleared()
				}
		}
		builder.show()
	}

	private fun logText(activity: FragmentActivity, log: List<Long>): String {
		val format = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.MEDIUM)
		return activity.getString(R.string.secret_log_intro) + "\n\n" +
			log.asReversed().joinToString("\n") { format.format(java.util.Date(it)) }
	}

	/** Sets, changes or removes the duress PIN after checking the real one. */
	fun duressPin(activity: FragmentActivity, onChanged: () -> Unit) {
		if (rejectIfLocked(activity)) return
		showPinDialog(activity, R.string.secret_enter_pin) { current ->
			if (!SecretSpace.verifyPin(current)) {
				toastWrong(activity)
				return@showPinDialog
			}
			if (SecretSpace.hasDuressPin) {
				MaterialAlertDialogBuilder(activity)
					.setTitle(R.string.secret_duress_pin)
					.setItems(
						arrayOf(
							activity.getString(R.string.secret_duress_change),
							activity.getString(R.string.secret_duress_remove),
						),
					) { _, which ->
						if (which == 0) {
							askDuress(activity, onChanged)
						} else {
							SecretSpace.removeDuressPin()
							onChanged()
						}
					}
					.show()
			} else {
				askDuress(activity, onChanged)
			}
		}
	}

	private fun askDuress(activity: FragmentActivity, onChanged: () -> Unit) {
		showPinDialog(activity, R.string.secret_duress_pin) { pin ->
			if (pin.length < MIN_PIN_LENGTH) {
				Toast.makeText(activity, R.string.secret_pin_too_short, Toast.LENGTH_SHORT).show()
				return@showPinDialog
			}
			showPinDialog(activity, R.string.secret_confirm_pin) { repeated ->
				when {
					repeated != pin -> Toast.makeText(activity, R.string.secret_pin_mismatch, Toast.LENGTH_SHORT).show()
					!SecretSpace.setDuressPin(pin) -> Toast.makeText(activity, R.string.secret_duress_same, Toast.LENGTH_SHORT).show()
					else -> onChanged()
				}
			}
		}
	}

	/** Asks for a backup password, twice when [confirm] is set. */
	fun askPassword(activity: FragmentActivity, confirm: Boolean, onResult: (CharArray) -> Unit) {
		passwordDialog(activity, R.string.secret_backup_password) { password ->
			when {
				password.length < MIN_PASSWORD_LENGTH ->
					Toast.makeText(activity, R.string.secret_backup_short, Toast.LENGTH_SHORT).show()
				!confirm -> onResult(password.toCharArray())
				else -> passwordDialog(activity, R.string.secret_backup_confirm) { repeated ->
					if (repeated == password) {
						onResult(password.toCharArray())
					} else {
						Toast.makeText(activity, R.string.secret_backup_mismatch, Toast.LENGTH_SHORT).show()
					}
				}
			}
		}
	}

	private fun passwordDialog(activity: FragmentActivity, titleRes: Int, onResult: (String) -> Unit) {
		val input = EditText(activity).apply {
			inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
			setSingleLine()
		}
		val padding = (24 * activity.resources.displayMetrics.density).toInt()
		val container = FrameLayout(activity).apply {
			setPadding(padding, padding / 3, padding, 0)
			addView(input, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
		}
		MaterialAlertDialogBuilder(activity)
			.setTitle(titleRes)
			.setView(container)
			.setPositiveButton(android.R.string.ok) { _, _ -> onResult(input.text.toString()) }
			.setNegativeButton(android.R.string.cancel, null)
			.create()
			.apply { window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
			.show()
	}

	private fun rejectIfLocked(activity: FragmentActivity): Boolean {
		val left = SecretSpace.lockoutRemainingMs
		if (left <= 0) return false
		val seconds = ((left + 999) / 1000).toInt()
		Toast.makeText(activity, activity.getString(R.string.secret_locked_out, seconds), Toast.LENGTH_SHORT).show()
		return true
	}

	private fun toastWrong(activity: FragmentActivity) {
		val left = SecretSpace.lockoutRemainingMs
		if (left > 0) rejectIfLocked(activity)
		else Toast.makeText(activity, R.string.secret_wrong_pin, Toast.LENGTH_SHORT).show()
	}

	/** The hidden setup: creates the PIN and the secret code, or only the code when a PIN already exists. */
	fun setup(activity: FragmentActivity) {
		when {
			!SecretSpace.hasPin -> askNewPin(activity, andCode = true)
			!SecretSpace.hasCode -> {
				if (rejectIfLocked(activity)) return
				showPinDialog(activity, R.string.secret_enter_pin) { pin ->
					if (SecretSpace.verifyPin(pin)) {
						askCode(activity) {
							Toast.makeText(activity, R.string.secret_code_saved, Toast.LENGTH_SHORT).show()
						}
					} else {
						toastWrong(activity)
					}
				}
			}
		}
	}

	/** Changes the secret code after checking the PIN. */
	fun changeCode(activity: FragmentActivity) {
		if (rejectIfLocked(activity)) return
		showPinDialog(activity, R.string.secret_enter_pin) { pin ->
			if (SecretSpace.verifyPin(pin)) {
				askCode(activity) {
					Toast.makeText(activity, R.string.secret_code_saved, Toast.LENGTH_SHORT).show()
				}
			} else {
				toastWrong(activity)
			}
		}
	}

	private fun askCode(activity: FragmentActivity, onDone: () -> Unit) {
		passwordDialog(activity, R.string.secret_code_title) { typed ->
			val code = typed.trim()
			if (code.length < MIN_CODE_LENGTH) {
				Toast.makeText(activity, R.string.secret_code_short, Toast.LENGTH_SHORT).show()
				return@passwordDialog
			}
			passwordDialog(activity, R.string.secret_code_confirm) { repeated ->
				if (repeated.trim() == code) {
					SecretSpace.setCode(code)
					onDone()
				} else {
					Toast.makeText(activity, R.string.secret_code_mismatch, Toast.LENGTH_SHORT).show()
				}
			}
		}
	}

	private fun askNewPin(activity: FragmentActivity, andCode: Boolean = false) {
		showPinDialog(activity, R.string.secret_set_pin) { pin ->
			if (pin.length < MIN_PIN_LENGTH) {
				Toast.makeText(activity, R.string.secret_pin_too_short, Toast.LENGTH_SHORT).show()
				return@showPinDialog
			}
			showPinDialog(activity, R.string.secret_confirm_pin) { repeated ->
				if (repeated == pin) {
					SecretSpace.setPin(pin)
					if (andCode) {
						askCode(activity) { offerBiometric(activity) }
					} else {
						offerBiometric(activity)
					}
				} else {
					Toast.makeText(activity, R.string.secret_pin_mismatch, Toast.LENGTH_SHORT).show()
				}
			}
		}
	}

	/** Asks how to unlock. Skipped when the device has no usable fingerprint. */
	private fun offerBiometric(activity: FragmentActivity) {
		if (!canUseBiometric(activity)) {
			SecretSpace.enter(activity)
			return
		}
		MaterialAlertDialogBuilder(activity)
			.setTitle(R.string.secret_unlock_method)
			.setCancelable(false)
			.setItems(
				arrayOf(
					activity.getString(R.string.secret_method_fingerprint),
					activity.getString(R.string.secret_method_pin),
				),
			) { _, which ->
				SecretSpace.isBiometricEnabled = which == 0
				SecretSpace.enter(activity)
			}
			.show()
	}

	/** Changes the PIN after checking the current one. */
	fun changePin(activity: FragmentActivity) {
		if (rejectIfLocked(activity)) return
		showPinDialog(activity, R.string.secret_enter_pin) { current ->
			if (!SecretSpace.verifyPin(current)) {
				toastWrong(activity)
				return@showPinDialog
			}
			showPinDialog(activity, R.string.secret_set_pin) { pin ->
				if (pin.length < MIN_PIN_LENGTH) {
					Toast.makeText(activity, R.string.secret_pin_too_short, Toast.LENGTH_SHORT).show()
					return@showPinDialog
				}
				showPinDialog(activity, R.string.secret_confirm_pin) { repeated ->
					if (repeated == pin) {
						SecretSpace.setPin(pin)
					} else {
						Toast.makeText(activity, R.string.secret_pin_mismatch, Toast.LENGTH_SHORT).show()
					}
				}
			}
		}
	}

	/** Deletes the whole secret space after the PIN and a confirmation. */
	fun deleteSpace(activity: FragmentActivity) {
		if (rejectIfLocked(activity)) return
		showPinDialog(activity, R.string.secret_enter_pin) { pin ->
			if (!SecretSpace.verifyPin(pin)) {
				toastWrong(activity)
				return@showPinDialog
			}
			MaterialAlertDialogBuilder(activity)
				.setTitle(R.string.secret_delete)
				.setMessage(R.string.secret_delete_confirm)
				.setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(R.string.secret_delete) { _, _ -> SecretSpace.delete(activity) }
				.show()
		}
	}

	/** Turns fingerprint unlock on or off; returns the resulting state. */
	fun setBiometric(activity: FragmentActivity, enabled: Boolean): Boolean {
		val result = enabled && canUseBiometric(activity)
		if (enabled && !result) {
			Toast.makeText(activity, R.string.secret_biometric_unavailable, Toast.LENGTH_SHORT).show()
		}
		SecretSpace.isBiometricEnabled = result
		return result
	}

	private fun askBiometric(activity: FragmentActivity) {
		val prompt = BiometricPrompt(
			activity,
			ContextCompat.getMainExecutor(activity),
			object : BiometricPrompt.AuthenticationCallback() {
				override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
					proceed(activity)
				}

				override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
					if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_CANCELED) {
						askPin(activity)
					}
				}
			},
		)
		prompt.authenticate(
			BiometricPrompt.PromptInfo.Builder()
				.setTitle(activity.getString(R.string.secret_enter_pin))
				.setAllowedAuthenticators(BIOMETRIC_WEAK)
				.setNegativeButtonText(activity.getString(R.string.secret_use_pin))
				.build(),
		)
	}

	private fun canUseBiometric(activity: FragmentActivity) =
		BiometricManager.from(activity).canAuthenticate(BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS

	/** A keypad dialog; the PIN never goes through the system keyboard. */
	private fun showPinDialog(activity: FragmentActivity, titleRes: Int, onResult: (String) -> Unit) {
		val density = activity.resources.displayMetrics.density
		val pin = StringBuilder()
		val dots = TextView(activity).apply {
			textSize = 22f
			gravity = Gravity.CENTER
			letterSpacing = 0.3f
		}
		fun refresh() {
			val total = maxOf(MIN_PIN_LENGTH, pin.length)
			dots.text = "\u25CF".repeat(pin.length) + "\u25CB".repeat(total - pin.length)
		}
		refresh()
		val grid = GridLayout(activity).apply {
			columnCount = 3
			useDefaultMargins = false
		}
		fun key(label: String, onClick: () -> Unit, onLong: (() -> Unit)? = null) {
			val button = MaterialButton(
				activity,
				null,
				com.google.android.material.R.attr.materialButtonOutlinedStyle,
			).apply {
				text = label
				textSize = 22f
				isAllCaps = false
				setOnClickListener { onClick() }
				onLong?.let { action -> setOnLongClickListener { action(); true } }
			}
			grid.addView(
				button,
				GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
					width = 0
					height = (60 * density).toInt()
					setMargins((3 * density).toInt(), (3 * density).toInt(), (3 * density).toInt(), (3 * density).toInt())
				},
			)
		}
		fun digit(d: Int) = key(d.toString(), {
			if (pin.length < MAX_PIN_LENGTH) {
				pin.append(d)
				refresh()
			}
		})
		(1..9).forEach(::digit)
		key(" ", {})
		digit(0)
		key("\u232B", {
			if (pin.isNotEmpty()) {
				pin.setLength(pin.length - 1)
				refresh()
			}
		}, {
			pin.setLength(0)
			refresh()
		})
		val padding = (20 * density).toInt()
		val container = LinearLayout(activity).apply {
			orientation = LinearLayout.VERTICAL
			setPadding(padding, padding / 2, padding, 0)
			addView(dots, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
			addView(
				grid,
				LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
					.apply { topMargin = padding / 2 },
			)
		}
		MaterialAlertDialogBuilder(activity)
			.setTitle(titleRes)
			.setView(container)
			.setPositiveButton(android.R.string.ok) { _, _ ->
				val result = pin.toString()
				pin.setLength(0)
				onResult(result)
			}
			.setNegativeButton(android.R.string.cancel, null)
			.create()
			.apply { window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
			.show()
	}
}
