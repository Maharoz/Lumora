package com.personal.lumora

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.personal.lumora.data.Scanner
import com.personal.lumora.data.Store
import com.personal.lumora.data.SyncClient
import com.personal.lumora.ui.CourseScreen
import com.personal.lumora.ui.HomeScreen
import com.personal.lumora.ui.LumoraTheme
import com.personal.lumora.ui.TextCourseScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    /** True while the activity is shown as a picture-in-picture window. */
    val inPip = mutableStateOf(false)

    /** Set by the course screen: whether leaving the app should start PiP (video playing). */
    var autoPip: () -> Boolean = { false }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
        )
        super.onCreate(savedInstanceState)
        Store.init(this)

        setContent {
            LumoraTheme {
                var openRoot by rememberSaveable { mutableStateOf<String?>(null) }
                val root = openRoot
                if (root == null) {
                    HomeScreen(onOpenCourse = { openRoot = it })
                } else {
                    BackHandler { openRoot = null }
                    // A folder with an HTML course page and no videos opens as a text course.
                    val textPage = remember(root) { Scanner.textCoursePage(root) }
                    if (textPage != null) TextCourseScreen(root = root, page = textPage, onBack = { openRoot = null })
                    else CourseScreen(root = root, onBack = { openRoot = null })
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch { SyncClient.syncNow() }
    }

    // ---------- storage permission ----------
    fun hasFileAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

    fun requestFileAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } else {
            requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE), 1)
        }
    }

    // ---------- fullscreen / system bars ----------
    fun setFullscreen(on: Boolean) {
        requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    fun setSystemBarsHidden(hidden: Boolean) {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (hidden) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            c.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // ---------- picture-in-picture ----------
    fun enterPip() {
        runCatching {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (autoPip()) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip.value = isInPictureInPictureMode
    }
}
