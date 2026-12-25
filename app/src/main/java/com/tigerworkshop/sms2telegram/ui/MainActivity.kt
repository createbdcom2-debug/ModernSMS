package com.tigerworkshop.sms2telegram.ui

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.tigerworkshop.sms2telegram.R
import com.tigerworkshop.sms2telegram.data.PendingMessageOutbox
import com.tigerworkshop.sms2telegram.data.PinCode
import com.tigerworkshop.sms2telegram.data.PinLockRepository
import com.tigerworkshop.sms2telegram.data.SettingsRepository
import com.tigerworkshop.sms2telegram.data.StatusUpdateBus
import com.tigerworkshop.sms2telegram.data.TelegramChatInfo
import com.tigerworkshop.sms2telegram.data.TelegramDeliveryWorker
import com.tigerworkshop.sms2telegram.data.TelegramForwarder
import com.tigerworkshop.sms2telegram.databinding.ActivityMainBinding
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var pinLockRepository: PinLockRepository
    private lateinit var pendingMessageOutbox: PendingMessageOutbox
    private var pinUnlocked = false
    private var pinDialog: AlertDialog? = null
    private val telegramForwarder = TelegramForwarder()
    private val timeFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ssZ", Locale.US)

    private enum class WizardStep { STEP0_WELCOME, STEP1_CONFIG, STEP2_PERMISSION, STEP3_SUMMARY }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            updatePermissionUi()
            if (granted) {
                showToast(getString(R.string.step2_completed))

                // Enable forwarding by default once permission is granted
                settingsRepository.setForwardingEnabled(true)

                // Move to step 3 automatically once permission is granted
                showStep(WizardStep.STEP3_SUMMARY)
            } else {
                showToast(getString(R.string.permission_required_message), Toast.LENGTH_LONG)

                // Check if we should show rationale (user can still be asked)
                // If false, it means "don't ask again" was selected
                // Only available on API 23+
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.RECEIVE_SMS)) {
                    showSmsPermissionDeniedDialog()
                }
            }
        }

    private val phoneStatePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                // Permission granted, enable the feature
                settingsRepository.setShowSimNameEnabled(true)
                binding.switchShowSimName.isChecked = true
                showToast(getString(R.string.phone_state_permission_granted))
            } else {
                // Permission denied, keep toggle off
                binding.switchShowSimName.isChecked = false
                settingsRepository.setShowSimNameEnabled(false)

                // Check if we should show rationale (user can still be asked)
                // If false, it means "don't ask again" was selected
                // Only available on API 23+
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.READ_PHONE_STATE)) {
                    showPermissionDeniedDialog()
                }
            }
            updateSummarySwitches()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)

        settingsRepository = SettingsRepository(this)
        pinLockRepository = PinLockRepository(this)
        pendingMessageOutbox = PendingMessageOutbox(this)
        settingsRepository.applyDefaultSwitchesOnce()

        bindListeners()
        updatePermissionUi()
        updateLastStatus()
        observeStatusUpdates()
        initWizardInitialStep()

        binding.inputToken.doAfterTextChanged {
            val hasToken = !it.isNullOrBlank()
            binding.buttonGetChatId.isEnabled = hasToken
            if (hasToken) {
                binding.inputLayoutToken.error = null
            }
        }
        binding.inputChatId.doAfterTextChanged {
            if (!it.isNullOrBlank()) {
                binding.inputLayoutChatId.error = null
            }
        }
        binding.inputLayoutToken.setStartIconOnClickListener {
            pasteTokenFromClipboard()
        }
    }

    private fun showToast(message: String, duration: Int = Toast.LENGTH_SHORT) {
        val view = LayoutInflater.from(this).inflate(R.layout.view_toast_dark, null)
        view.findViewById<TextView>(R.id.text_toast).text = message
        val offsetPx = (24 * resources.displayMetrics.density).toInt()
        Toast(applicationContext).apply {
            this.view = view
            this.duration = duration
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, offsetPx)
            show()
        }
    }

    private fun pasteTokenFromClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val value = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
        if (value.isNullOrEmpty()) {
            showToast(getString(R.string.toast_clipboard_empty))
            return
        }
        binding.inputToken.setText(value)
        binding.inputToken.setSelection(value.length)
        showToast(getString(R.string.toast_token_pasted))
    }

    private fun initWizardInitialStep() {
        val settings = settingsRepository.loadSettings()
        val hasSettings = settings != null
        if (hasSettings) {
            binding.inputToken.setText(settings!!.apiToken)
            binding.inputChatId.setText(settings.chatId)
        }
        binding.buttonGetChatId.isEnabled = !binding.inputToken.text.isNullOrBlank()

        val hasPermission = hasSmsPermission()
        val initialStep = when {
            !hasSettings -> WizardStep.STEP1_CONFIG
            !hasPermission -> WizardStep.STEP2_PERMISSION
            else -> WizardStep.STEP3_SUMMARY
        }
        settingsRepository.setFirstLaunch(false)
        showStep(initialStep)
    }

    private fun showHelpDialog() {
        val steps = listOf(
            R.string.help_step1,
            R.string.help_step2,
            R.string.help_step3,
            R.string.help_note
        ).joinToString(separator = "\n\n") { getString(it) }

        AlertDialog.Builder(this)
            .setTitle(R.string.help_title)
            .setMessage(steps)
            .setPositiveButton(R.string.help_open_botfather) { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, "https://t.me/BotFather".toUri()))
                } catch (_: Exception) {
                    showToast("No browser installed")
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openHowToUsePage() {
        val uri = "https://github.com/imTigger/SMS2Telegram/tree/main?tab=readme-ov-file#how-to-use".toUri()
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            showToast("No browser installed")
        }
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu?): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_how_to_use -> {
                openHowToUsePage()
                true
            }
            R.id.action_enable_pin -> {
                showPinSetupFlow(
                    allowCancel = true,
                    titleRes = R.string.pin_setup_title,
                    messageRes = R.string.pin_setup_message,
                    successMessageRes = R.string.pin_enabled
                )
                true
            }
            R.id.action_change_pin -> {
                showPinVerificationDialog(allowCancel = true) {
                    showPinSetupFlow(
                        allowCancel = true,
                        titleRes = R.string.pin_change_title,
                        messageRes = R.string.pin_change_message,
                        successMessageRes = R.string.pin_changed
                    )
                }
                true
            }
            R.id.action_disable_pin -> {
                showPinVerificationDialog(allowCancel = true) {
                    showPinDisableConfirmation()
                }
                true
            }
            R.id.action_reset_app -> {
                showResetConfirmation()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onPrepareOptionsMenu(menu: android.view.Menu): Boolean {
        val pinEnabled = pinLockRepository.hasPin()
        menu.findItem(R.id.action_enable_pin).isVisible =
            !pinEnabled && pinLockRepository.isPinDisabled()
        menu.findItem(R.id.action_change_pin).isVisible = pinEnabled
        menu.findItem(R.id.action_disable_pin).isVisible = pinEnabled
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onPostResume() {
        super.onPostResume()
        if (::pinLockRepository.isInitialized) {
            requirePinAuthentication()
        }
    }

    override fun onStop() {
        if (::pinLockRepository.isInitialized && pinLockRepository.hasPin()) {
            pinUnlocked = false
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        super.onStop()
    }

    override fun onDestroy() {
        pinDialog?.dismiss()
        pinDialog = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        updateLastStatus()

        // Refresh permission status in case user granted permission in settings
        if (binding.containerStep3.isVisible) {
            updateSummarySwitches()
        }
    }

    private fun requirePinAuthentication() {
        if (pinUnlocked || pinDialog?.isShowing == true) return

        if (pinLockRepository.hasPin()) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            showPinVerificationDialog()
        } else if (pinLockRepository.isPinDisabled()) {
            pinUnlocked = true
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            showPinSetupFlow(
                allowCancel = false,
                titleRes = R.string.pin_setup_title,
                messageRes = R.string.pin_setup_message,
                successMessageRes = R.string.pin_enabled
            )
        }
    }

    private fun showPinSetupFlow(
        allowCancel: Boolean,
        titleRes: Int,
        messageRes: Int,
        successMessageRes: Int
    ) {
        showPinInputDialog(titleRes, messageRes, allowCancel) { pin, _, dialog ->
            dialog.dismiss()
            showPinConfirmationDialog(pin, allowCancel, successMessageRes)
        }
    }

    private fun showPinConfirmationDialog(
        pin: String,
        allowCancel: Boolean,
        successMessageRes: Int
    ) {
        showPinInputDialog(
            R.string.pin_confirm_title,
            R.string.pin_confirm_message,
            allowCancel
        ) { confirmation, inputLayout, dialog ->
            if (confirmation != pin) {
                inputLayout.error = getString(R.string.pin_mismatch)
                inputLayout.editText?.text?.clear()
                return@showPinInputDialog
            }

            pinLockRepository.setPin(pin)
            pinUnlocked = true
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.dismiss()
            invalidateOptionsMenu()
            showToast(getString(successMessageRes))
        }
    }

    private fun showPinVerificationDialog(
        allowCancel: Boolean = false,
        onVerified: () -> Unit = {}
    ) {
        showPinInputDialog(
            R.string.pin_unlock_title,
            R.string.pin_unlock_message,
            allowCancel
        ) { pin, inputLayout, dialog ->
            when (val result = pinLockRepository.verifyPin(pin)) {
                PinLockRepository.VerificationResult.Verified -> {
                    pinUnlocked = true
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    dialog.dismiss()
                    onVerified()
                }
                PinLockRepository.VerificationResult.Incorrect -> {
                    inputLayout.error = getString(R.string.pin_incorrect)
                    inputLayout.editText?.text?.clear()
                }
                is PinLockRepository.VerificationResult.LockedOut -> {
                    inputLayout.error = getString(
                        R.string.pin_locked_out,
                        result.retryAfterSeconds
                    )
                    inputLayout.editText?.text?.clear()
                }
            }
        }
    }

    private fun showPinInputDialog(
        titleRes: Int,
        messageRes: Int,
        allowCancel: Boolean,
        onSubmit: (String, TextInputLayout, AlertDialog) -> Unit
    ) {
        if (pinDialog?.isShowing == true) return

        val inputLayout = TextInputLayout(this).apply {
            hint = getString(R.string.pin_hint)
            isErrorEnabled = true
        }
        val input = TextInputEditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(PinCode.LENGTH))
            isSaveEnabled = false
            isSingleLine = true
            doAfterTextChanged { if (!it.isNullOrEmpty()) inputLayout.error = null }
        }
        inputLayout.addView(
            input,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val horizontalPadding = (24 * resources.displayMetrics.density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(horizontalPadding, 0, horizontalPadding, 0)
            addView(inputLayout)
        }

        val builder = AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setMessage(messageRes)
            .setView(content)
            .setPositiveButton(R.string.pin_submit, null)
            .setCancelable(allowCancel)
        if (allowCancel) {
            builder.setNegativeButton(android.R.string.cancel, null)
        }

        val dialog = builder.create()
        pinDialog = dialog
        dialog.setOnDismissListener {
            if (pinDialog === dialog) pinDialog = null
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text?.toString().orEmpty()
                if (!PinCode.isValid(value)) {
                    inputLayout.error = getString(R.string.pin_invalid)
                } else {
                    inputLayout.error = null
                    onSubmit(value, inputLayout, dialog)
                }
            }
            input.requestFocus()
            dialog.window?.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            )
        }
        dialog.show()
    }

    private fun showPinDisableConfirmation() {
        AlertDialog.Builder(this)
            .setTitle(R.string.pin_disable_title)
            .setMessage(R.string.pin_disable_message)
            .setPositiveButton(R.string.pin_disable_confirm) { _, _ ->
                pinLockRepository.clearPin()
                pinUnlocked = true
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                invalidateOptionsMenu()
                showToast(getString(R.string.pin_disabled))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun observeStatusUpdates() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                StatusUpdateBus.updates.collect {
                    updateLastStatus()
                }
            }
        }
    }

    private fun bindListeners() {
        binding.buttonStep0Continue.setOnClickListener {
            settingsRepository.setFirstLaunch(false)
            showStep(WizardStep.STEP1_CONFIG)
        }

        // Step 1 button: validate & continue
        binding.buttonValidateAndContinue.setOnClickListener {
            validateAndContinue()
        }

        binding.buttonGetChatId.setOnClickListener {
            fetchChatIds()
        }

        // Small helper link: show in-app instructions modal
        binding.buttonLearnHowToObtain.setOnClickListener {
            showHelpDialog()
        }

        // Step 2: request permission
        binding.buttonRequestPermission.setOnClickListener {
            requestPermissionIfNeeded()
        }

        // Step 3: forwarding switch
        binding.switchForwarding.setOnCheckedChangeListener { view, isChecked ->
            if (!view.isPressed) return@setOnCheckedChangeListener
            settingsRepository.setForwardingEnabled(isChecked)
            updateLastStatus()

            val message = if (isChecked) {
                getString(R.string.forwarding_enabled)
            } else {
                getString(R.string.forwarding_disabled)
            }
            showToast(message)

            if (isChecked && pendingMessageOutbox.pendingCount() > 0) {
                TelegramDeliveryWorker.enqueue(this)
            }
        }

        // Step 3: show SIM name switch
        binding.switchShowSimName.setOnCheckedChangeListener { view, isChecked ->
            if (!view.isPressed) return@setOnCheckedChangeListener

            if (isChecked && !hasPhoneStatePermission()) {
                binding.switchShowSimName.isChecked = false
                showSimNamePermissionExplanationDialog()
            } else {
                settingsRepository.setShowSimNameEnabled(isChecked)
            }
        }

        binding.switchDeviceInfo.setOnCheckedChangeListener { view, isChecked ->
            if (!view.isPressed) return@setOnCheckedChangeListener
            settingsRepository.setDeviceInfoEnabled(isChecked)
        }

        // Step 4: test message
        binding.buttonTestMessage.setOnClickListener {
            sendTestMessage()
        }

        binding.buttonRetryPending.setOnClickListener {
            retryPendingMessages()
        }

    }

    private fun showStep(step: WizardStep) {
        binding.containerStep0.isVisible = step == WizardStep.STEP0_WELCOME
        binding.containerStep1.isVisible = step == WizardStep.STEP1_CONFIG
        binding.containerStep2.isVisible = step == WizardStep.STEP2_PERMISSION
        binding.containerStep3.isVisible = step == WizardStep.STEP3_SUMMARY

        // Update step 3 status texts whenever we enter it
        if (step == WizardStep.STEP3_SUMMARY) {
            updateSummarySwitches()
            updateLastStatus()
        }
    }

    private fun updateSummarySwitches() {
        binding.switchShowSimName.isChecked = settingsRepository.isShowSimNameEnabled()
        binding.switchDeviceInfo.isChecked = settingsRepository.isDeviceInfoEnabled()
    }

    private fun validateAndContinue() {
        val token = binding.inputToken.text?.toString()?.trim().orEmpty()
        val chatId = binding.inputChatId.text?.toString()?.trim().orEmpty()

        var hasError = false

        if (token.isBlank()) {
            binding.inputLayoutToken.error = getString(R.string.hint_api_token)
            hasError = true
        } else {
            binding.inputLayoutToken.error = null
        }

        if (chatId.isBlank()) {
            binding.inputLayoutChatId.error = getString(R.string.error_chat_id_required)
            hasError = true
        } else {
            binding.inputLayoutChatId.error = null
        }

        if (hasError) return

        lifecycleScope.launch {
            binding.buttonValidateAndContinue.isEnabled = false
            binding.buttonValidateAndContinue.text = getString(R.string.validating)
            try {
                val result = telegramForwarder.sendMessage(
                    token = token,
                    chatId = chatId,
                    message = getString(R.string.test_message_body)
                )

                if (result.isSuccess) {
                    // Save settings only when validation passes
                    settingsRepository.saveSettings(token, chatId)
                    val successText = timeFormatter.format(Date()) + " " + getString(R.string.test_message_success)
                    settingsRepository.saveLastForwardStatus(successText)
                    if (pendingMessageOutbox.pendingCount() > 0 && settingsRepository.isForwardingEnabled()) {
                        TelegramDeliveryWorker.enqueue(this@MainActivity)
                    }

                    showToast(getString(R.string.step1_completed))

                    updateLastStatus()

                    // Proceed to next step depending on permission state
                    if (hasSmsPermission()) {
                        showStep(WizardStep.STEP3_SUMMARY)
                    } else {
                        showStep(WizardStep.STEP2_PERMISSION)
                    }
                } else {
                    val errorMessage = result.exceptionOrNull()?.localizedMessage ?: "unknown error"
                    val errorText = timeFormatter.format(Date()) + " " + getString(
                        R.string.test_message_error,
                        errorMessage
                    )
                    settingsRepository.saveLastForwardStatus(errorText)
                    showToast(errorMessage, Toast.LENGTH_LONG)
                    updateLastStatus()
                }
            } finally {
                binding.buttonValidateAndContinue.isEnabled = true
                binding.buttonValidateAndContinue.text = getString(R.string.label_validate_and_continue)
            }
        }
    }

    private fun showResetConfirmation() {
        AlertDialog.Builder(this)
            .setTitle(R.string.reset_confirm_title)
            .setMessage(R.string.reset_confirm_message)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                resetApp()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showPermissionDeniedDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.permission_denied_title)
            .setMessage(R.string.permission_denied_message)
            .setPositiveButton(R.string.open_settings) { _, _ ->
                openAppSettings()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showSimNamePermissionExplanationDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.sim_name_permission_explanation_title)
            .setMessage(R.string.sim_name_permission_explanation_message)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                phoneStatePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showSmsPermissionDeniedDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.sms_permission_denied_title)
            .setMessage(R.string.sms_permission_denied_message)
            .setPositiveButton(R.string.open_settings) { _, _ ->
                openAppSettings()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            showToast("Unable to open settings")
        }
    }

    private fun resetApp() {
        // Clear stored settings and status
        settingsRepository.setFirstLaunch(false)
        settingsRepository.saveSettings("", "")
        settingsRepository.saveLastForwardStatus("")
        settingsRepository.setForwardingEnabled(true)
        settingsRepository.setShowSimNameEnabled(true)
        settingsRepository.setDeviceInfoEnabled(true)
        pendingMessageOutbox.clear()
        TelegramDeliveryWorker.cancel(this)

        binding.inputToken.setText("")
        binding.inputChatId.setText("")
        binding.switchForwarding.isChecked = true
        binding.switchShowSimName.isChecked = true
        binding.switchDeviceInfo.isChecked = true
        binding.buttonGetChatId.isEnabled = false
        binding.buttonGetChatId.text = getString(R.string.button_get_chat_id)
        updateLastStatus()
        showStep(WizardStep.STEP1_CONFIG)
    }

    private fun hasSmsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECEIVE_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasPhoneStatePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestPermissionIfNeeded() {
        if (hasSmsPermission()) {
            // Already granted, move on to summary
            showStep(WizardStep.STEP3_SUMMARY)
        } else {
            permissionLauncher.launch(Manifest.permission.RECEIVE_SMS)
        }
    }

    private fun updatePermissionUi() {
        val granted = hasSmsPermission()

        val statusText = if (granted) {
            getString(R.string.permission_granted)
        } else {
            getString(R.string.permission_denied)
        }

        binding.textPermission.text =
            getString(R.string.label_permission_status, statusText)
    }

    private fun updateLastStatus() {
        val forwardingEnabled = settingsRepository.isForwardingEnabled()
        if (binding.switchForwarding.isChecked != forwardingEnabled) {
            binding.switchForwarding.isChecked = forwardingEnabled
        }

        val pendingCount = pendingMessageOutbox.pendingCount()
        binding.buttonRetryPending.isEnabled =
            pendingCount > 0 && forwardingEnabled && settingsRepository.loadSettings() != null
    }

    private fun sendTestMessage() {
        val settings = settingsRepository.loadSettings()
        if (settings == null) {
            showToast(getString(R.string.label_not_configured))
            return
        }

        lifecycleScope.launch {
            binding.buttonTestMessage.isEnabled = false
            try {
                val result = telegramForwarder.sendMessage(
                    token = settings.apiToken,
                    chatId = settings.chatId,
                    message = getString(R.string.test_message_body)
                )

                if (result.isSuccess) {
                    val successText = timeFormatter.format(Date()) + " " + getString(R.string.test_message_success)
                    settingsRepository.saveLastForwardStatus(successText)
                    showToast(successText)
                } else {
                    val errorText = timeFormatter.format(Date()) + " " + getString(
                        R.string.test_message_error,
                        result.exceptionOrNull()?.localizedMessage ?: "unknown error"
                    )
                    settingsRepository.saveLastForwardStatus(errorText)
                    showToast(errorText, Toast.LENGTH_LONG)
                }
                updateLastStatus()
            } finally {
                binding.buttonTestMessage.isEnabled = true
            }
        }
    }

    private fun retryPendingMessages() {
        val pendingCount = pendingMessageOutbox.pendingCount()
        if (pendingCount == 0) {
            showToast(getString(R.string.retry_pending_none))
            updateLastStatus()
            return
        }

        if (!settingsRepository.isForwardingEnabled()) {
            showToast(getString(R.string.retry_pending_enable_forwarding), Toast.LENGTH_LONG)
            updateLastStatus()
            return
        }

        if (settingsRepository.loadSettings() == null) {
            showToast(getString(R.string.label_not_configured))
            updateLastStatus()
            return
        }

        settingsRepository.saveLastForwardStatus(
            timeFormatter.format(Date()) + " " + getString(R.string.retry_pending_scheduled, pendingCount)
        )
        TelegramDeliveryWorker.enqueue(this)
        updateLastStatus()
        showToast(getString(R.string.retry_pending_started))
    }

    private fun showPendingMessagesDialog() {
        val pendingMessages = pendingMessageOutbox.listAll()
        val dialogMessage = if (pendingMessages.isEmpty()) {
            getString(R.string.pending_messages_empty)
        } else {
            pendingMessages.mapIndexed { index, pendingMessage ->
                buildString {
                    appendLine(
                        getString(
                            R.string.pending_message_entry_title,
                            index + 1,
                            pendingMessage.sender,
                            timeFormatter.format(Date(pendingMessage.queuedAtMillis))
                        )
                    )
                    append(pendingMessage.message)
                }
            }.joinToString(separator = "\n\n")
        }

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.pending_messages_dialog_title, pendingMessages.size))
            .setMessage(dialogMessage)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun fetchChatIds() {
        val token = binding.inputToken.text?.toString()?.trim().orEmpty()
        if (token.isBlank()) {
            binding.inputLayoutToken.error = getString(R.string.hint_api_token)
            return
        }

        lifecycleScope.launch {
            toggleChatFetchUi(true)
            try {
                val result = telegramForwarder.fetchUpdates(token)
                if (result.isSuccess) {
                    val chats = result.getOrNull().orEmpty()
                    if (chats.isEmpty()) {
                        showToast(getString(R.string.chat_id_empty))
                    } else {
                        showChatSelectionDialog(chats)
                    }
                } else {
                    val message = result.exceptionOrNull()?.localizedMessage ?: "unknown error"
                    showToast(getString(R.string.chat_id_fetch_error, message), Toast.LENGTH_LONG)
                }
            } finally {
                toggleChatFetchUi(false)
            }
        }
    }

    private fun toggleChatFetchUi(loading: Boolean) {
        binding.buttonGetChatId.isEnabled = !loading
        binding.buttonGetChatId.text = if (loading) {
            getString(R.string.button_get_chat_id_loading)
        } else {
            getString(R.string.button_get_chat_id)
        }
    }

    private fun showChatSelectionDialog(chats: List<TelegramChatInfo>) {
        val entries = chats.map { chat ->
            val labelName = when {
                !chat.title.isNullOrBlank() -> chat.title
                !chat.firstName.isNullOrBlank() -> chat.firstName
                else -> chat.id.toString()
            }
            val usernameSuffix = if (!chat.username.isNullOrBlank()) " (@${chat.username})" else ""
            "$labelName$usernameSuffix: ID = ${chat.id}"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle(R.string.chat_id_selection_title)
            .setItems(entries) { _, which ->
                val selected = chats[which]
                binding.inputChatId.setText(selected.id.toString())
                binding.inputLayoutChatId.error = null
                showToast(getString(R.string.chat_id_selected))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
