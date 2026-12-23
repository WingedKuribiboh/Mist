package com.mist.launcher.keyboard

import android.content.res.Configuration
import android.content.res.Resources
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import kotlin.math.abs

class MistIme : InputMethodService() {

    private val state = KeyboardState()
    private var board: KeyboardView? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreateInputView(): View =
        KeyboardView(this, state, ::apply).also {
            it.atTop = getPreferences().getBoolean("atTop", false)
            board = it
        }

    private fun getPreferences() = getSharedPreferences("keyboard", MODE_PRIVATE)

    // Never the full-screen editor: the app stays on screen and slides up above the board.
    override fun onEvaluateFullscreenMode() = false

    // The Flip 2's Android build ignores onEvaluateFullscreenMode() and forces the full-screen editor
    // whenever the orientation is landscape (apart from a fixed list of other keyboards). The only input
    // to that decision we can reach is the configuration it reads, so report portrait while it decides.
    private var deciding: Resources? = null

    override fun updateFullscreenMode() {
        val portrait = Configuration(super.getResources().configuration).apply {
            orientation = Configuration.ORIENTATION_PORTRAIT
        }
        deciding = createConfigurationContext(portrait).resources
        try {
            super.updateFullscreenMode()
        } finally {
            deciding = null
        }
    }

    override fun getResources(): Resources = deciding ?: super.getResources()

    // Show even though the device has a physical gamepad.
    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (!restarting) state.reset()
        board?.invalidate()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        releaseController()
        board?.cancelTouches()
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val view = board ?: return
        if (!view.atTop || !isInputViewShown) return
        // At the top the board floats over the app: take no space and only catch touches on itself.
        val height = window.window?.decorView?.height ?: return
        outInsets.contentTopInsets = height
        outInsets.visibleTopInsets = height
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        val at = IntArray(2).also(view::getLocationInWindow)
        outInsets.touchableRegion.set(view.boardBounds().apply { offset(at[0], at[1]) })
    }

    // ---- effects

    private fun apply(effect: Effect) {
        when (effect) {
            is Effect.Type -> currentInputConnection?.commitText(effect.text, 1)
            is Effect.Command -> when (effect.act) {
                Act.BACKSPACE -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                Act.TAB -> sendDownUpKeyEvents(KeyEvent.KEYCODE_TAB)
                Act.LEFT -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT)
                Act.RIGHT -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
                Act.SPACE -> currentInputConnection?.commitText(" ", 1)
                Act.ENTER -> enter()
                Act.PASTE -> currentInputConnection?.performContextMenuAction(android.R.id.paste)
                Act.MOVE -> board?.let {
                    it.atTop = !it.atTop
                    getPreferences().edit().putBoolean("atTop", it.atTop).apply()
                }
                Act.CLOSE -> requestHideSelf(0)
                Act.TEXT, Act.SHIFT, Act.CAPS, Act.LAYER -> Unit // handled by KeyboardState
            }
        }
    }

    /** Runs the field's action (Search, Send, Go...) if it has one, otherwise inserts a newline. */
    private fun enter() {
        val options = currentInputEditorInfo?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val custom = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0 &&
            action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
        if (custom) currentInputConnection?.performEditorAction(action) else sendKeyChar('\n')
    }

    private fun press(key: Key) {
        state.press(key)?.let(::apply)
        board?.invalidate()
    }

    // ---- controller buttons

    private val repeating = mutableMapOf<Int, Runnable>()
    private val swallowed = mutableSetOf<Int>()
    private var selectHeld = false

    private fun startRepeat(code: Int, action: () -> Unit) {
        stopRepeat(code)
        action()
        val task = object : Runnable {
            override fun run() {
                action()
                handler.postDelayed(this, 70)
            }
        }
        repeating[code] = task
        handler.postDelayed(task, 350)
    }

    private fun stopRepeat(code: Int) {
        repeating.remove(code)?.let(handler::removeCallbacks)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_SELECT && event.repeatCount == 0) {
            selectHeld = true
            chordUsed = false
        }
        // Select + X stands in for Steam + X.
        if (keyCode == KeyEvent.KEYCODE_BUTTON_X && selectHeld && event.repeatCount == 0) {
            if (isInputViewShown) requestHideSelf(0) else requestShowSelf(0)
            swallowed += keyCode
            chordUsed = true
            return true
        }
        if (!isInputViewShown || !handles(keyCode)) return super.onKeyDown(keyCode, event)
        swallowed += keyCode
        if (event.repeatCount > 0) return true
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> startRepeat(keyCode) { dpad(Dir.UP) }
            KeyEvent.KEYCODE_DPAD_DOWN -> startRepeat(keyCode) { dpad(Dir.DOWN) }
            KeyEvent.KEYCODE_DPAD_LEFT -> startRepeat(keyCode) { dpad(Dir.LEFT) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> startRepeat(keyCode) { dpad(Dir.RIGHT) }
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER -> state.selected?.let { key ->
                if (key.act == Act.BACKSPACE) startRepeat(keyCode) { press(key) } else press(key)
            } ?: dpad(Dir.RIGHT)
            KeyEvent.KEYCODE_BUTTON_X -> startRepeat(keyCode) { apply(Effect.Command(Act.BACKSPACE)) }
            KeyEvent.KEYCODE_BUTTON_Y -> startRepeat(keyCode) { apply(Effect.Command(Act.SPACE)) }
            KeyEvent.KEYCODE_BUTTON_L1 -> startRepeat(keyCode) { apply(Effect.Command(Act.LEFT)) }
            KeyEvent.KEYCODE_BUTTON_R1 -> startRepeat(keyCode) { apply(Effect.Command(Act.RIGHT)) }
            KeyEvent.KEYCODE_BUTTON_L2 -> l2.key(true)
            KeyEvent.KEYCODE_BUTTON_R2 -> r2.key(true)
            KeyEvent.KEYCODE_BUTTON_THUMBL -> press(state.keyUnder(state.left))
            KeyEvent.KEYCODE_BUTTON_THUMBR -> press(state.keyUnder(state.right))
            KeyEvent.KEYCODE_BUTTON_START -> apply(Effect.Command(Act.MOVE))
            KeyEvent.KEYCODE_BUTTON_B -> requestHideSelf(0)
            // Select acts on release, so that Select + X does not also switch layers.
            KeyEvent.KEYCODE_BUTTON_SELECT -> Unit
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) {
            selectHeld = false
            if (!swallowed.remove(keyCode)) return super.onKeyUp(keyCode, event)
            if (isInputViewShown && !chordUsed) {
                state.toggleLayer()
                board?.invalidate()
            }
            return true
        }
        stopRepeat(keyCode)
        if (keyCode == KeyEvent.KEYCODE_BUTTON_L2) l2.key(false)
        if (keyCode == KeyEvent.KEYCODE_BUTTON_R2) r2.key(false)
        // Swallow the release of anything we swallowed the press of, even if we have since closed.
        return swallowed.remove(keyCode) || super.onKeyUp(keyCode, event)
    }

    private var chordUsed = false

    private fun handles(code: Int) = when (code) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER -> true
        else -> KeyEvent.isGamepadButton(code)
    }

    private fun dpad(dir: Dir) {
        state.move(dir)
        board?.invalidate()
    }

    // With a stick cursor showing, a trigger clicks it, like a Deck trackpad.
    // Otherwise L2 is Shift and R2 is Enter.
    private fun leftTrigger(down: Boolean) {
        if (down && state.left.visible) press(state.keyUnder(state.left))
        else state.shiftHeld = down
        board?.invalidate()
    }

    private fun rightTrigger(down: Boolean) {
        if (!down) return
        if (state.right.visible) press(state.keyUnder(state.right)) else apply(Effect.Command(Act.ENTER))
    }

    private val l2 = Trigger(::leftTrigger)
    private val r2 = Trigger(::rightTrigger)

    // ---- sticks, hat and analog triggers

    private var leftX = 0f
    private var leftY = 0f
    private var rightX = 0f
    private var rightY = 0f
    private var hatX = 0
    private var hatY = 0
    private var lastFrame = 0L
    private var animating = false

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val joystick = event.isFromSource(InputDevice.SOURCE_JOYSTICK) && event.actionMasked == MotionEvent.ACTION_MOVE
        if (!joystick || !isInputViewShown) return super.onGenericMotionEvent(event)

        leftX = event.getAxisValue(MotionEvent.AXIS_X)
        leftY = event.getAxisValue(MotionEvent.AXIS_Y)
        rightX = event.getAxisValue(MotionEvent.AXIS_Z)
        rightY = event.getAxisValue(MotionEvent.AXIS_RZ)

        val x = event.getAxisValue(MotionEvent.AXIS_HAT_X).toInt()
        val y = event.getAxisValue(MotionEvent.AXIS_HAT_Y).toInt()
        if (x != hatX) {
            stopRepeat(HAT_X)
            if (x != 0) startRepeat(HAT_X) { dpad(if (x < 0) Dir.LEFT else Dir.RIGHT) }
            hatX = x
        }
        if (y != hatY) {
            stopRepeat(HAT_Y)
            if (y != 0) startRepeat(HAT_Y) { dpad(if (y < 0) Dir.UP else Dir.DOWN) }
            hatY = y
        }

        // A pad may report a trigger as an axis, a key or both, and claiming to have the key
        // does not mean it sends it. So both are read, and Trigger fires once per press.
        fun value(a: Int, b: Int) = maxOf(event.getAxisValue(a), event.getAxisValue(b))
        l2.axis(value(MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE))
        r2.axis(value(MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS))
        if (!animating && maxOf(abs(leftX), abs(leftY), abs(rightX), abs(rightY)) >= Cursor.DEADZONE) {
            animating = true
            lastFrame = SystemClock.uptimeMillis()
            Choreographer.getInstance().postFrameCallback(frame)
        }
        return true
    }

    /** Sticks report only changes, so cursor movement is driven per frame. */
    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!animating) return
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastFrame) / 1000f
            lastFrame = now
            state.left.update(leftX, leftY, dt)
            state.right.update(rightX, rightY, dt)
            board?.invalidate()
            animating = state.left.visible || state.right.visible
            if (animating) Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun releaseController() {
        repeating.keys.toList().forEach(::stopRepeat)
        animating = false
        Choreographer.getInstance().removeFrameCallback(frame)
        leftX = 0f; leftY = 0f; rightX = 0f; rightY = 0f
        hatX = 0; hatY = 0
        l2.clear(); r2.clear()
        state.shiftHeld = false
    }

    private companion object {
        // Repeat slots for the hat axes; negative so they never collide with key codes.
        const val HAT_X = -1
        const val HAT_Y = -2
    }
}
