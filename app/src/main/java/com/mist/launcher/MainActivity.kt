package com.mist.launcher

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.mist.launcher.ui.AppRoot
import com.mist.launcher.ui.confirm
import com.mist.launcher.ui.cycleSort
import com.mist.launcher.ui.downloadsMenu
import com.mist.launcher.ui.libraryMenu
import com.mist.launcher.ui.searchLibrary

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private var leftTriggerHeld = false
    private var rightTriggerHeld = false
    private var leftKeyHeld = false
    private var rightKeyHeld = false
    private var lastTrigger = 0L

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onFolderPicked(uri)
    }
    private val gnFolderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onGnFolderPicked(uri)
    }
    private val artFolderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onArtFolderPicked(uri)
    }
    private val biosFolderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onBiosFolderPicked(uri)
    }
    private val savesFolderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onSavesFolderPicked(uri)
    }
    private val ps2MemcardFolderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onPs2MemcardFolderPicked(uri)
    }
    private val imagePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onImagePicked(uri)
    }
    private val ledCalPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onLedCalPicked(uri)
    }
    private val settingsExportPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.onSettingsExportPicked(uri)
    }
    private val settingsImportPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onSettingsImportPicked(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = vm.back()
            },
        )
        vm.openFolderPicker = { runCatching { folderPicker.launch(null) }.onFailure { vm.toast("No folder picker available.") } }
        vm.openGnFolderPicker = { runCatching { gnFolderPicker.launch(null) }.onFailure { vm.toast("No folder picker available.") } }
        vm.openArtFolderPicker = { runCatching { artFolderPicker.launch(null) }.onFailure { vm.toast("No folder picker available.") } }
        vm.openBiosFolderPicker = { runCatching { biosFolderPicker.launch(null) }.onFailure { vm.toast("No folder picker available.") } }
        vm.openSavesFolderPicker = { runCatching { savesFolderPicker.launch(null) }.onFailure { vm.toast("No folder picker available.") } }
        vm.openPs2MemcardFolderPicker = { runCatching { ps2MemcardFolderPicker.launch(null) }.onFailure { vm.toast("No folder picker available.") } }
        vm.openImagePicker = { runCatching { imagePicker.launch(arrayOf("image/*")) }.onFailure { vm.toast("No file picker available.") } }
        vm.openLedCalPicker = { runCatching { ledCalPicker.launch(arrayOf("application/json")) }.onFailure { vm.toast("No file picker available.") } }
        vm.openSettingsExportPicker = {
            runCatching { settingsExportPicker.launch(com.mist.launcher.data.SettingsExport.suggestedFileName()) }
                .onFailure { vm.toast("No file picker available.") }
        }
        vm.openSettingsImportPicker = { runCatching { settingsImportPicker.launch(arrayOf("application/json")) }.onFailure { vm.toast("No file picker available.") } }
        // Asked once, the first time a download starts, so the progress notification can show.
        val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
        vm.requestNotifications = {
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        val raOfflineProxyPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
        vm.requestRaOfflineProxyPermission = {
            if (com.mist.launcher.data.RaOfflineProxy.isInstalled(this) && !com.mist.launcher.data.RaOfflineProxy.hasPermission(this)) {
                raOfflineProxyPermission.launch(com.mist.launcher.data.RaOfflineProxy.READ_AWARDS_PERMISSION)
            }
        }
        vm.requestRaOfflineProxyPermission()
        setContent { AppRoot(vm) }
        openRequestedSection(intent)
    }

    /** Coming back from another app, Home starts again from the far left. */
    override fun onRestart() {
        super.onRestart()
        if (vm.section == Section.HOME) vm.resetHome()
        // New installs in GameNative show up when you come back.
        vm.syncGameNative(quiet = true)
    }

    /** The overlay menu asks for a section by name. */
    private fun openRequestedSection(intent: Intent?): Boolean {
        if (vm.setupStep != null) return false
        val section = intent?.getStringExtra(EXTRA_SECTION)?.let { name -> Section.entries.firstOrNull { it.name == name } } ?: return false
        intent.removeExtra(EXTRA_SECTION)
        vm.closeOverlays()
        vm.go(section)
        return true
    }

    companion object {
        const val EXTRA_SECTION = "mist.section"
    }

    /** Pressing the system Home button while Mist is the launcher returns to its Home section. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home does not leave the setup; B steps back through it.
        if (vm.setupStep != null) return
        if (openRequestedSection(intent)) return
        // The left-edge swipe, passed on by the system module.
        if (intent.getBooleanExtra("mist.menu", false)) {
            if (!vm.sidebarOpen) vm.toggleSidebar()
            return
        }
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                // Home pressed while Mist is already showing: that is the menu button.
                vm.toggleSidebar()
            } else {
                vm.closeOverlays()
                vm.go(Section.HOME)
            }
        }
    }

    /** Once: offer to do the permission setup with root, if the device has it. */
    private fun offerRoot() {
        // The guided setup has its own place for this.
        if (com.mist.launcher.data.Root.offered(this) || !vm.overlays.isEmpty() || vm.setupStep != null) return
        if (!com.mist.launcher.data.Root.available() && !com.mist.launcher.data.Root.tempRootAvailable()) return
        com.mist.launcher.data.Root.markOffered(this)
        vm.confirm(
            // Menu titles are one line.
            "Use root for setup and installs?",
            "Use root",
        ) {
            vm.closeOverlays()
            vm.useRoot()
        }
    }

    override fun onResume() {
        super.onResume()
        offerRoot()
        vm.resumes++
        hideSystemBars()
        vm.refresh()
        vm.checkAutoUploadOnResume()
        vm.checkAchievementsSyncOnResume()
        com.mist.launcher.sidepanel.Ambient.setVisible(true)
        setBlackWallpaperIfDefaultLauncher()
    }

    /** Once Mist is the default launcher, a plain black wallpaper is what should ever show through —
     * any photo or color underneath was only ever meant for whatever launcher came before this one. */
    private fun setBlackWallpaperIfDefaultLauncher() {
        val prefs = getSharedPreferences("mist_wallpaper", MODE_PRIVATE)
        if (prefs.getBoolean("setBlack", false)) return
        val home = packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
        )
        if (home?.activityInfo?.packageName != packageName) return
        runCatching {
            val black = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
                .apply { eraseColor(android.graphics.Color.BLACK) }
            android.app.WallpaperManager.getInstance(this).setBitmap(black)
        }.onSuccess { prefs.edit().putBoolean("setBlack", true).apply() }
    }

    override fun onStop() {
        LaunchOrigin.clear(now = true)
        super.onStop()
    }

    override fun onPause() {
        com.mist.launcher.sidepanel.Ambient.setVisible(false)
        vm.flush()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    // The d-pad and left stick are turned into focus movement by Android itself.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (vm.sidebarOpen && vm.sideMenu?.handleKey(event) == true) return true
        val swap = vm.data.settings.swapAB
        val confirm = if (swap) KeyEvent.KEYCODE_BUTTON_B else KeyEvent.KEYCODE_BUTTON_A
        val cancel = if (swap) KeyEvent.KEYCODE_BUTTON_A else KeyEvent.KEYCODE_BUTTON_B
        val released = event.action == KeyEvent.ACTION_UP && !event.isCanceled
        val firstDown = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
        val free = vm.overlays.isEmpty() && !vm.sidebarOpen && vm.setupStep == null && vm.achievementsItemId == null
        when (event.keyCode) {
            confirm -> return super.dispatchKeyEvent(
                KeyEvent(
                    event.downTime, event.eventTime, event.action, KeyEvent.KEYCODE_DPAD_CENTER,
                    event.repeatCount, event.metaState, event.deviceId, event.scanCode, event.flags, event.source,
                ),
            )
            cancel -> if (released) vm.back()
            // The Flip 2's Home button reaches apps as a Back key from the controller, so it is the menu
            // button here. Back from anywhere else (system navigation) keeps its normal meaning.
            KeyEvent.KEYCODE_BACK -> {
                if (!event.isFromSource(InputDevice.SOURCE_GAMEPAD)) return super.dispatchKeyEvent(event)
                if (released) {
                    when {
                        vm.overlays.isNotEmpty() -> vm.pop()
                        vm.achievementsItemId != null -> vm.closeAchievements()
                        else -> vm.toggleSidebar()
                    }
                }
            }
            KeyEvent.KEYCODE_BUTTON_MODE -> if (released && vm.overlays.isEmpty() && vm.achievementsItemId == null) vm.toggleSidebar()
            KeyEvent.KEYCODE_BUTTON_L1 -> if (event.action == KeyEvent.ACTION_DOWN) trigger(-1)
            KeyEvent.KEYCODE_BUTTON_R1 -> if (event.action == KeyEvent.ACTION_DOWN) trigger(1)
            // One pull arrives both as this key and as an axis value; whichever comes first counts.
            KeyEvent.KEYCODE_BUTTON_L2 -> {
                if (firstDown && !leftTriggerHeld) letter(-1)
                leftKeyHeld = event.action == KeyEvent.ACTION_DOWN
            }
            KeyEvent.KEYCODE_BUTTON_R2 -> {
                if (firstDown && !rightTriggerHeld) letter(1)
                rightKeyHeld = event.action == KeyEvent.ACTION_DOWN
            }
            KeyEvent.KEYCODE_BUTTON_Y -> if (released && free) vm.focusedOptions?.invoke()
            KeyEvent.KEYCODE_BUTTON_X -> if (released && free && vm.section == Section.LIBRARY) cycleSort(vm)
            KeyEvent.KEYCODE_BUTTON_START -> if (released && free) {
                if (vm.section == Section.LIBRARY) libraryMenu(vm) else vm.go(Section.SETTINGS)
            }
            KeyEvent.KEYCODE_BUTTON_SELECT -> if (released && free) {
                if (vm.section == Section.LIBRARY) searchLibrary(vm) else if (vm.downloads.isNotEmpty() || vm.firmwareDownloads.isNotEmpty()) downloadsMenu(vm)
            }
            else -> return super.dispatchKeyEvent(event)
        }
        return true
    }

    /** Some controllers report triggers only as analog axes, others also as keys. */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_JOYSTICK) && event.action == MotionEvent.ACTION_MOVE) {
            val left = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
            val right = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
            // Held from the point it fires until nearly released, however slowly it is pulled.
            if (left > 0.6f && !leftTriggerHeld) {
                if (!leftKeyHeld) letter(-1)
                leftTriggerHeld = true
            } else if (left < 0.3f) {
                leftTriggerHeld = false
            }
            if (right > 0.6f && !rightTriggerHeld) {
                if (!rightKeyHeld) letter(1)
                rightTriggerHeld = true
            } else if (right < 0.3f) {
                rightTriggerHeld = false
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    /** L2 and R2: skip to the previous or next letter in the list on screen. */
    private fun letter(step: Int) {
        if (vm.overlays.isEmpty() && !vm.sidebarOpen) vm.letterJump?.invoke(step)
    }

    private fun trigger(step: Int) {
        val now = SystemClock.uptimeMillis()
        if (now - lastTrigger < 200) return
        lastTrigger = now
        if (vm.overlays.isEmpty() && !vm.sidebarOpen && vm.achievementsItemId == null && vm.section == Section.LIBRARY) {
            com.mist.launcher.sidepanel.Cues.step()
            vm.cycleTab(step)
        }
    }
}
