package com.tigerworkshop.sms2telegram.ui

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.text.InputFilter
import android.text.Spanned
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.animation.LinearInterpolator
import android.widget.EditText
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.tigerworkshop.sms2telegram.R
import com.tigerworkshop.sms2telegram.data.DeviceInfo
import com.tigerworkshop.sms2telegram.data.PinCode
import com.tigerworkshop.sms2telegram.data.PinLockRepository
import com.tigerworkshop.sms2telegram.data.SettingsRepository
import com.tigerworkshop.sms2telegram.data.TelegramForwarder
import com.tigerworkshop.sms2telegram.databinding.ActivityHomeBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

/**
 * Minimal two-screen UI with a single shared 6-slot PIN input overlay:
 *  1) Enter PIN lock overlay (also used for first-run setup, confirmation and PIN management)
 *  2) Unlocked home (clickable app logo + dual-tone NOTEPAD wordmark + hairline divider)
 */
class HomeActivity : AppCompatActivity() {
    private lateinit var binding: ActivityHomeBinding
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var pinLockRepository: PinLockRepository
    private val telegramForwarder = TelegramForwarder()
    private val timeFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ssZ", Locale.US)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val slotBackgrounds = intArrayOf(
        R.drawable.bg_pin_slot_default,
        R.drawable.bg_pin_slot_filled,
        R.drawable.bg_pin_slot_active,
        R.drawable.bg_pin_slot_error
    )
    private val slotIds = intArrayOf(
        R.id.slot_0, R.id.slot_1, R.id.slot_2, R.id.slot_3, R.id.slot_4, R.id.slot_5
    )
    private val caretIds = intArrayOf(
        R.id.caret_0, R.id.caret_1, R.id.caret_2, R.id.caret_3, R.id.caret_4, R.id.caret_5
    )
    private val dotIds = intArrayOf(
        R.id.dot_0, R.id.dot_1, R.id.dot_2, R.id.dot_3, R.id.dot_4, R.id.dot_5
    )

    private var pinUnlocked = false
    private var pinFocused = false
    private var isVerifying = false
    private var pinError: String? = null
    private var autoSubmitRunnable: Runnable? = null
    private var toastRunnable: Runnable? = null
    private var isFilteringInput = false
    private var hasAutoOpenedSetup = false
    private var hasRequestedRuntimePermissions = false
    private var hasShownPermanentPermissionDialog = false

    private val runtimePermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results.containsKey(Manifest.permission.RECEIVE_SMS) &&
                results[Manifest.permission.RECEIVE_SMS] == true
            ) {
                settingsRepository.setForwardingEnabled(true)
            }
            results[Manifest.permission.READ_PHONE_STATE]?.let { granted ->
                settingsRepository.setShowSimNameEnabled(granted)
            }

            val smsDenied = results.containsKey(Manifest.permission.RECEIVE_SMS) &&
                results[Manifest.permission.RECEIVE_SMS] != true
            val phoneDenied = results.containsKey(Manifest.permission.READ_PHONE_STATE) &&
                results[Manifest.permission.READ_PHONE_STATE] != true

            if (smsDenied || phoneDenied) {
                showPermissionFollowUp(smsDenied, phoneDenied)
            }
        }

    private var pinMode = PinMode.NONE
    private var pinFlow = PinFlow.NONE
    private var pendingPin: String? = null
    private var pinActionCancellable = false

    private enum class PinMode { NONE, SETUP, CONFIRM, UNLOCK }
    private enum class PinFlow { NONE, FIRST_SETUP, ENABLE, CHANGE, DISABLE }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.rootHome.background = ObsidianBackdropDrawable(this)
        binding.containerHome.clipChildren = false

        val density = resources.displayMetrics.density
        val cardWidth = min(
            resources.displayMetrics.widthPixels - (40 * density).toInt(),
            (390 * density).toInt()
        )
        binding.pinCard.layoutParams =
            (binding.pinCard.layoutParams as android.widget.FrameLayout.LayoutParams)
                .apply { width = cardWidth }

        settingsRepository = SettingsRepository(this)
        pinLockRepository = PinLockRepository(this)
        settingsRepository.applyDefaultSwitchesOnce()
        pinLockRepository.ensureDefaultPin()

        if (savedInstanceState != null) {
            pinMode = PinMode.valueOf(savedInstanceState.getString(KEY_PIN_MODE, PinMode.NONE.name))
            pinFlow = PinFlow.valueOf(savedInstanceState.getString(KEY_PIN_FLOW, PinFlow.NONE.name))
            pendingPin = savedInstanceState.getString(KEY_PENDING_PIN)
            pinActionCancellable = savedInstanceState.getBoolean(KEY_PIN_CANCELLABLE)
        }

        bindHome()
        bindPinInput()
        bindBackNavigation()

        if (savedInstanceState == null) {
            handleLaunchIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PIN_MODE, pinMode.name)
        outState.putString(KEY_PIN_FLOW, pinFlow.name)
        outState.putString(KEY_PENDING_PIN, pendingPin)
        outState.putBoolean(KEY_PIN_CANCELLABLE, pinActionCancellable)
    }

    override fun onPostResume() {
        super.onPostResume()
        if (!::pinLockRepository.isInitialized) return
        if (pinMode != PinMode.NONE) {
            focusPinInput()
            return
        }
        if (pinLockRepository.hasPin() && !pinUnlocked) {
            showLock()
        } else {
            showHome()
        }
    }

    override fun onStop() {
        if (::pinLockRepository.isInitialized && pinLockRepository.hasPin() &&
            pinMode == PinMode.NONE
        ) {
            // Automatically re-lock whenever the app loses visibility / goes to background.
            pinUnlocked = false
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        super.onStop()
    }

    override fun onDestroy() {
        clearAutoSubmit()
        toastRunnable?.let { mainHandler.removeCallbacks(it) }
        super.onDestroy()
    }

    private fun handleLaunchIntent(intent: Intent?) {
        when (intent?.getStringExtra(EXTRA_PIN_ACTION)) {
            ACTION_SETUP -> {
                if (!pinLockRepository.hasPin() && !pinLockRepository.isPinDisabled()) {
                    startPinOverlay(
                        R.string.pin_setup_title, PinMode.SETUP, PinFlow.ENABLE, cancellable = true
                    )
                } else {
                    showHome()
                }
            }
            ACTION_CHANGE -> {
                if (pinLockRepository.hasPin()) {
                    startPinOverlay(
                        R.string.pin_unlock_title, PinMode.UNLOCK, PinFlow.CHANGE, cancellable = true
                    )
                } else {
                    showHome()
                }
            }
            ACTION_DISABLE -> {
                if (pinLockRepository.hasPin()) {
                    startPinOverlay(
                        R.string.pin_unlock_title, PinMode.UNLOCK, PinFlow.DISABLE, cancellable = true
                    )
                } else {
                    pinUnlocked = true
                    showHome()
                    showToast(getString(R.string.pin_disabled))
                }
            }
            else -> {
                // First launch: set up the PIN in the same overlay before anything else.
                if (!pinLockRepository.hasPin() && !pinLockRepository.isPinDisabled()) {
                    startPinOverlay(
                        R.string.pin_setup_title, PinMode.SETUP, PinFlow.FIRST_SETUP,
                        cancellable = false
                    )
                }
            }
        }
    }

    private fun bindBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (pinMode == PinMode.NONE) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                } else if (pinActionCancellable) {
                    cancelPinFlow()
                }
                // Non-cancellable PIN overlay cannot be bypassed with Back.
            }
        })
    }

    private fun cancelPinFlow() {
        pinMode = PinMode.NONE
        pinFlow = PinFlow.NONE
        pendingPin = null
        pinActionCancellable = false
        showHome()
    }

    private fun openSetup() {
        startActivity(Intent(this, MainActivity::class.java))
    }

    private fun bindHome() {
        binding.buttonLogo.setOnFocusChangeListener { _, hasFocus ->
            binding.logoFrame.foreground = if (hasFocus) {
                val d = resources.displayMetrics.density
                val ring = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 34f * d
                    setStroke((2f * d).toInt(), Color.parseColor("#00F0FF"))
                }
                InsetDrawable(ring, -(10 * d).toInt())
            } else {
                null
            }
        }

        binding.buttonLogo.setOnClickListener {
            sendTestMessage()
        }

        // Hidden entry point to settings / setup wizard without adding visual elements.
        binding.buttonLogo.setOnLongClickListener {
            openSetup()
            true
        }
    }

    private fun bindPinInput() {
        binding.inputPin.filters = arrayOf(
            AsciiDigitFilter(),
            InputFilter.LengthFilter(PinCode.LENGTH)
        )
        binding.pinInputFrame.setOnClickListener { binding.inputPin.requestFocus() }

        binding.inputPin.setOnFocusChangeListener { _, hasFocus ->
            pinFocused = hasFocus
            renderSlots(binding.inputPin.text?.toString().orEmpty())
        }

        binding.inputPin.doAfterTextChanged { editable ->
            if (isFilteringInput) return@doAfterTextChanged
            clearAutoSubmit()
            val raw = editable?.toString().orEmpty()
            val digits = raw.filter { it in '0'..'9' }.take(PinCode.LENGTH)
            if (digits != raw) {
                isFilteringInput = true
                binding.inputPin.setText(digits)
                binding.inputPin.setSelection(digits.length)
                isFilteringInput = false
                return@doAfterTextChanged
            }
            pinError = null
            renderSlots(digits)
            if (PinCode.isValid(digits) && !isVerifying) {
                autoSubmitRunnable = Runnable {
                    autoSubmitRunnable = null
                    submitPin(digits)
                }.also { mainHandler.postDelayed(it, 90) }
            }
        }

        binding.inputPin.setOnEditorActionListener { _, actionId, event ->
            val isEnter = actionId == EditorInfo.IME_ACTION_DONE ||
                actionId == EditorInfo.IME_NULL ||
                (event != null && event.keyCode == android.view.KeyEvent.KEYCODE_ENTER)
            if (!isEnter) return@setOnEditorActionListener false
            clearAutoSubmit()
            val digits = binding.inputPin.text?.toString().orEmpty()
            if (PinCode.isValid(digits)) {
                submitPin(digits)
                true
            } else {
                false
            }
        }
    }

    private fun startPinOverlay(
        titleRes: Int,
        mode: PinMode,
        flow: PinFlow,
        cancellable: Boolean
    ) {
        pinMode = mode
        pinFlow = flow
        pinActionCancellable = cancellable
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        binding.containerHome.visibility = View.INVISIBLE
        binding.containerHome.isEnabled = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            binding.containerHome.setRenderEffect(
                android.graphics.RenderEffect.createBlurEffect(
                    16f, 16f, android.graphics.Shader.TileMode.CLAMP
                )
            )
        }
        binding.textPinTitle.setText(titleRes)
        binding.containerLock.visibility = View.VISIBLE
        pinError = null
        isVerifying = false
        binding.inputPin.setText("")
        renderSlots("")
        focusPinInput()
    }

    private fun showLock() {
        startPinOverlay(
            R.string.pin_unlock_title, PinMode.UNLOCK, PinFlow.NONE, cancellable = false
        )
    }

    private fun focusPinInput() {
        binding.inputPin.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(binding.inputPin, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun showHome() {
        pinMode = PinMode.NONE
        pinFlow = PinFlow.NONE
        pendingPin = null
        pinActionCancellable = false
        binding.containerLock.visibility = View.GONE
        binding.containerHome.visibility = View.VISIBLE
        binding.containerHome.isEnabled = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            binding.containerHome.setRenderEffect(null)
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        hideKeyboard()

        // Only open the configuration wizard if the built-in settings were deliberately cleared.
        if (!hasAutoOpenedSetup && settingsRepository.loadDestinations().isEmpty()) {
            hasAutoOpenedSetup = true
            openSetup()
        }

        // On first unlock, ask only for Android runtime permissions — no setup screens.
        if (!hasRequestedRuntimePermissions) {
            requestMissingRuntimePermissions()
        }
    }

    private fun requestMissingRuntimePermissions() {
        val permissions = mutableListOf<String>()
        if (!hasSmsPermission()) permissions.add(Manifest.permission.RECEIVE_SMS)
        if (!hasPhoneStatePermission()) permissions.add(Manifest.permission.READ_PHONE_STATE)
        if (permissions.isEmpty()) return

        hasRequestedRuntimePermissions = true
        runtimePermissionsLauncher.launch(permissions.toTypedArray())
    }

    private fun showPermissionFollowUp(smsDenied: Boolean, phoneDenied: Boolean) {
        val smsPermanentlyDenied = smsDenied &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !shouldShowRequestPermissionRationale(Manifest.permission.RECEIVE_SMS)
        val phonePermanentlyDenied = phoneDenied &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !shouldShowRequestPermissionRationale(Manifest.permission.READ_PHONE_STATE)

        if (!smsPermanentlyDenied && !phonePermanentlyDenied) return
        if (hasShownPermanentPermissionDialog) return
        hasShownPermanentPermissionDialog = true

        val deniedLabel = if (smsPermanentlyDenied && phonePermanentlyDenied) {
            "SMS and SIM information"
        } else if (smsPermanentlyDenied) {
            "SMS"
        } else {
            "SIM information"
        }

        AlertDialog.Builder(this)
            .setTitle("Permission required")
            .setMessage("$deniedLabel permission was denied. Enable it in app settings to continue.")
            .setPositiveButton("Open Settings") { _, _ ->
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.rootHome.windowToken, 0)
    }

    private fun clearAutoSubmit() {
        autoSubmitRunnable?.let { mainHandler.removeCallbacks(it) }
        autoSubmitRunnable = null
    }

    private fun submitPin(pin: String) {
        if (isVerifying || !PinCode.isValid(pin)) return
        clearAutoSubmit()
        isVerifying = true
        pinError = null
        renderSlots(pin)

        when (pinMode) {
            PinMode.SETUP -> {
                pendingPin = pin
                isVerifying = false
                startPinOverlay(
                    R.string.pin_confirm_title, PinMode.CONFIRM, pinFlow, pinActionCancellable
                )
            }
            PinMode.CONFIRM -> {
                isVerifying = false
                if (pin != pendingPin) {
                    showPinError(getString(R.string.pin_mismatch))
                    return
                }
                val completedFlow = pinFlow
                pinLockRepository.setPin(pin)
                pendingPin = null
                pinUnlocked = true
                showHome()
                showToast(
                    getString(
                        if (completedFlow == PinFlow.CHANGE) R.string.pin_changed
                        else R.string.pin_enabled
                    )
                )
            }
            PinMode.UNLOCK -> {
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.Default) { pinLockRepository.verifyPin(pin) }
                    isVerifying = false
                    when (result) {
                        PinLockRepository.VerificationResult.Verified -> {
                            when (pinFlow) {
                                PinFlow.CHANGE -> startPinOverlay(
                                    R.string.pin_change_title, PinMode.SETUP, PinFlow.CHANGE,
                                    cancellable = true
                                )
                                PinFlow.DISABLE -> {
                                    pinLockRepository.clearPin()
                                    pinUnlocked = true
                                    showHome()
                                    showToast(getString(R.string.pin_disabled))
                                }
                                else -> {
                                    pinUnlocked = true
                                    showHome()
                                }
                            }
                        }
                        PinLockRepository.VerificationResult.Incorrect -> {
                            showPinError(getString(R.string.pin_incorrect))
                        }
                        is PinLockRepository.VerificationResult.LockedOut -> {
                            showPinError(
                                getString(R.string.pin_locked_out, result.retryAfterSeconds)
                            )
                        }
                    }
                }
            }
            PinMode.NONE -> isVerifying = false
        }
    }

    private fun showPinError(message: String) {
        pinError = message
        isFilteringInput = true
        binding.inputPin.setText("")
        isFilteringInput = false
        renderSlots("")
        binding.inputPin.requestFocus()

        val feedback = binding.textPinFeedback
        feedback.text = message
        feedback.setTextColor(Color.parseColor("#FCA5A5"))

        // 280ms horizontal shake, disabled when system animations are off (reduced motion).
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled()) {
            ObjectAnimator.ofFloat(
                binding.pinCard, "translationX", 0f, -6f, 6f, -4f, 4f, 0f
            ).apply {
                duration = 280
                interpolator = LinearInterpolator()
                start()
            }
        }
    }

    private fun renderSlots(digits: String) {
        val error = pinError
        val activeIndex = min(digits.length, PinCode.LENGTH - 1)
        for (index in 0 until PinCode.LENGTH) {
            val slot = binding.root.findViewById<View>(slotIds[index])
            val caret = binding.root.findViewById<View>(caretIds[index])
            val dot = binding.root.findViewById<View>(dotIds[index])
            val isFilled = index < digits.length
            val isActive = pinFocused && !isVerifying &&
                ((index == activeIndex && digits.length < PinCode.LENGTH) ||
                    (index == PinCode.LENGTH - 1 && digits.length == PinCode.LENGTH))

            val state = when {
                error != null -> 3
                isFilled -> 1
                isActive -> 2
                else -> 0
            }
            slot.setBackgroundResource(slotBackgrounds[state])
            dot.visibility = if (error == null && isFilled) View.VISIBLE else View.GONE
            caret.visibility = if (error == null && !isFilled && isActive) View.VISIBLE else View.GONE
        }

        val feedback = binding.textPinFeedback
        when {
            isVerifying -> {
                feedback.text = getString(R.string.verifying).uppercase(Locale.US)
                feedback.setTextColor(Color.parseColor("#00F0FF"))
                feedback.letterSpacing = 0.08f
            }
            error != null -> {
                feedback.text = error
                feedback.setTextColor(Color.parseColor("#FCA5A5"))
                feedback.letterSpacing = 0.03f
            }
            else -> {
                feedback.text = ""
            }
        }
    }

    private fun showToast(message: String, isError: Boolean = false) {
        toastRunnable?.let { mainHandler.removeCallbacks(it) }
        binding.textToast.text = message
        binding.containerToast.visibility = View.VISIBLE
        toastRunnable = Runnable {
            toastRunnable = null
            binding.containerToast.visibility = View.GONE
        }.also { mainHandler.postDelayed(it, if (isError) 3600L else 2400L) }
    }

    private fun sendTestMessage() {
        val settings = settingsRepository.loadSettings()
        if (settings == null) {
            showToast(getString(R.string.label_not_configured))
            return
        }
        binding.buttonLogo.isEnabled = false
        binding.logoFrame.alpha = 0.6f
        lifecycleScope.launch {
            try {
                val result = telegramForwarder.sendMessage(
                    token = settings.apiToken,
                    chatId = settings.chatId,
                    message = buildTestMessage()
                )
                if (result.isSuccess) {
                    val status = timeFormatter.format(Date()) + " " +
                        getString(R.string.test_message_success)
                    settingsRepository.saveLastForwardStatus(status)
                    showToast(status)
                } else {
                    val message = timeFormatter.format(Date()) + " " + getString(
                        R.string.test_message_error,
                        result.exceptionOrNull()?.localizedMessage ?: "unknown error"
                    )
                    settingsRepository.saveLastForwardStatus(message)
                    showToast(message, isError = true)
                }
            } finally {
                binding.buttonLogo.isEnabled = true
                binding.logoFrame.alpha = 1f
            }
        }
    }

    /** Builds a test message using the same headers as a forwarded SMS. */
    private fun buildTestMessage(): String {
        var simSlot = -1
        var carrier: String? = null
        if (settingsRepository.isShowSimNameEnabled() &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 &&
            hasPhoneStatePermission()
        ) {
            val subscriptionManager =
                getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            val subscription = subscriptionManager?.activeSubscriptionInfoList?.firstOrNull()
            if (subscription != null) {
                simSlot = subscription.simSlotIndex
                carrier = subscription.carrierName?.toString()?.takeIf { it.isNotBlank() }
            }
        }

        return buildString {
            appendLine("From: NOTEPAD Test")
            appendLine(if (carrier != null) "SIM: #$simSlot - $carrier" else "SIM: #$simSlot")
            appendLine("Time: ${timeFormatter.format(Date())}")
            if (settingsRepository.isDeviceInfoEnabled()) {
                appendLine()
                appendLine(DeviceInfo.build(this@HomeActivity))
            }
            appendLine()
            append(getString(R.string.test_message_body))
        }
    }

    private fun hasSmsPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasPhoneStatePermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    private class AsciiDigitFilter : InputFilter {
        override fun filter(
            source: CharSequence?, start: Int, end: Int,
            dest: Spanned?, dstart: Int, dend: Int
        ): CharSequence? {
            val text = source?.subSequence(start, end)?.toString() ?: return ""
            return text.filter { it in '0'..'9' }.let { digits ->
                if (digits.length == text.length) null else digits
            }
        }
    }

    companion object {
        const val EXTRA_PIN_ACTION = "com.tigerworkshop.sms2telegram.EXTRA_PIN_ACTION"
        const val ACTION_SETUP = "setup"
        const val ACTION_CHANGE = "change"
        const val ACTION_DISABLE = "disable"

        private const val KEY_PIN_MODE = "pin_mode"
        private const val KEY_PIN_FLOW = "pin_flow"
        private const val KEY_PENDING_PIN = "pending_pin"
        private const val KEY_PIN_CANCELLABLE = "pin_cancellable"
    }
}
