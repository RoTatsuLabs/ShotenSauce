package org.koitharu.kotatsu.wrapped.ui

import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.util.ShareHelper
import org.koitharu.kotatsu.databinding.ActivityWrappedBinding
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import java.io.File
import javax.inject.Inject

/**
 * Shoten Wrapped: a full-screen story of the reading year. The system bars are hidden for the
 * length of it, and the app's own palette and fonts come from [DropSauceTheme] like everywhere else.
 */
@AndroidEntryPoint
class WrappedActivity : BaseActivity() {

	private lateinit var viewBinding: ActivityWrappedBinding

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel: WrappedViewModel by viewModels()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		viewBinding = ActivityWrappedBinding.inflate(layoutInflater)
		setContentView(viewBinding.root)
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
			window.attributes = window.attributes.apply {
				layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
			}
		}
		hideSystemBars()
		viewBinding.composeView.setViewCompositionStrategy(
			ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
		)
		viewBinding.composeView.setContent {
			DropSauceTheme {
				val state by viewModel.state.collectAsState()
				WrappedScreen(
					state = state,
					imageLoader = coil,
					onClose = ::finish,
					onShare = ::share,
					onSave = ::save,
					onVideo = ::saveVideo,
					onVideoFailed = ::videoFailed,
				)
			}
		}
	}

	override fun onWindowFocusChanged(hasFocus: Boolean) {
		super.onWindowFocusChanged(hasFocus)
		// The share sheet or a dialog brings the bars back; hide them again on return
		if (hasFocus) hideSystemBars()
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat = insets

	private fun hideSystemBars() {
		WindowCompat.getInsetsController(window, window.decorView).apply {
			systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
			hide(WindowInsetsCompat.Type.systemBars())
		}
	}

	private fun share(bitmap: Bitmap, year: Int, card: Int?) {
		lifecycleScope.launch {
			val file = withContext(Dispatchers.IO) {
				runCatching { WrappedExport.writeToCache(this@WrappedActivity, bitmap, year, card) }.getOrNull()
			}
			if (file == null) {
				Toast.makeText(this@WrappedActivity, R.string.error_occurred, Toast.LENGTH_SHORT).show()
			} else {
				ShareHelper(this@WrappedActivity).shareImage(file)
			}
		}
	}

	private fun save(bitmap: Bitmap, year: Int, card: Int?) {
		lifecycleScope.launch {
			val saved = withContext(Dispatchers.IO) { WrappedExport.saveToGallery(this@WrappedActivity, bitmap, year, card) }
			Toast.makeText(
				this@WrappedActivity,
				if (saved) R.string.wrapped_saved else R.string.wrapped_save_failed,
				Toast.LENGTH_SHORT,
			).show()
		}
	}

	private fun saveVideo(file: File, year: Int) {
		lifecycleScope.launch {
			val saved = withContext(Dispatchers.IO) { WrappedExport.saveVideo(this@WrappedActivity, file, year) }
			Toast.makeText(
				this@WrappedActivity,
				if (saved) R.string.wrapped_video_saved else R.string.wrapped_video_failed,
				Toast.LENGTH_SHORT,
			).show()
		}
	}

	private fun videoFailed() {
		Toast.makeText(this, R.string.wrapped_video_failed, Toast.LENGTH_SHORT).show()
	}
}
