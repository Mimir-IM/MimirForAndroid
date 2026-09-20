package com.revertron.mimir

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.MenuItem
import android.view.View
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.Spinner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatEditText
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.AppCompatTextView
import androidx.appcompat.widget.SwitchCompat
import androidx.appcompat.widget.Toolbar
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import org.bouncycastle.util.encoders.Hex
import java.io.ByteArrayOutputStream

/**
 * Activity for creating or editing a group chat via MediatorClient.
 *
 * Create mode flow:
 * 1. User fills in group name, description, and optionally selects an avatar
 * 2. On "Create" button click:
 *    - Connects to mediator server
 *    - Authenticates with user's key pair
 *    - Calls createChat() with group info
 *    - On success, opens GroupChatActivity with the new chat
 *
 * Edit mode flow:
 * 1. Loads existing chat info and pre-fills fields
 * 2. User modifies fields
 * 3. On "Save" button click:
 *    - Only sends changed fields to updateChatInfo()
 *    - On success, finishes activity with result
 */
class GroupChatEditActivity : BaseActivity() {

    companion object {
        const val TAG = "GroupChatEditActivity"

        // Mode constants
        const val EXTRA_MODE = "mode"
        const val MODE_CREATE = 0
        const val MODE_EDIT = 1

        /** Create mode: build a channel instead of a group. */
        const val EXTRA_CHANNEL = "channel"

        // Edit mode extras
        const val EXTRA_CHAT_ID = "chat_id"
        const val EXTRA_CHAT_NAME = "chat_name"
        const val EXTRA_CHAT_DESCRIPTION = "chat_description"
        const val EXTRA_MEDIATOR_ADDRESS = "mediator_address"

        // Constraints
        private const val MAX_NAME_LENGTH = 25
        private const val MAX_DESCRIPTION_LENGTH = 200
        private const val MAX_AVATAR_SIZE = 200 * 1024 // 200KB
    }

    private lateinit var avatarImage: AppCompatImageView
    private lateinit var nameEdit: AppCompatEditText
    private lateinit var descriptionEdit: AppCompatEditText
    private lateinit var nameCounter: AppCompatTextView
    private lateinit var descriptionCounter: AppCompatTextView
    private lateinit var actionButton: AppCompatButton
    private lateinit var progressOverlay: FrameLayout
    private lateinit var progressText: AppCompatTextView
    private lateinit var infoText: AppCompatTextView

    private var avatarBitmap: Bitmap? = null
    private var avatarBytes: ByteArray? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    // Mode and edit state
    private var mode: Int = MODE_CREATE

    /** Create mode: are we making a channel rather than a group? */
    private var isChannel: Boolean = false

    /** Mediators offered by the create-mode picker, in spinner order. */
    private var mediatorChoices = listOf<uniffi.mimir.StoredMediator>()
    private var chatId: Long = 0
    private var originalName: String = ""
    private var originalDescription: String = ""
    private var avatarChanged: Boolean = false

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { handleAvatarSelection(it) }
    }

    private val mediatorReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                "ACTION_MEDIATOR_CHAT_CREATED" -> {
                    val chatId = intent.getLongExtra("chat_id", 0)
                    val name = intent.getStringExtra("name")
                    val description = intent.getStringExtra("description")
                    val mediatorAddress = intent.getByteArrayExtra("mediator_address")

                    showProgress(false)
                    showShortSnackbar(
                        if (isChannel) R.string.channel_created_successfully
                        else R.string.chat_created_successfully
                    )

                    // Open the new group chat
                    val chatIntent = Intent(this@GroupChatEditActivity, GroupChatActivity::class.java)
                    chatIntent.putExtra(GroupChatActivity.EXTRA_CHAT_ID, chatId)
                    chatIntent.putExtra(GroupChatActivity.EXTRA_CHAT_NAME, name)
                    chatIntent.putExtra(GroupChatActivity.EXTRA_CHAT_DESCRIPTION, description)
                    chatIntent.putExtra(GroupChatActivity.EXTRA_IS_OWNER, true)
                    chatIntent.putExtra(GroupChatActivity.EXTRA_MEDIATOR_ADDRESS, mediatorAddress)
                    startActivity(chatIntent, animFromRight.toBundle())
                    finish()
                }
                "ACTION_MEDIATOR_CHAT_INFO_UPDATED" -> {
                    val intentChatId = intent.getLongExtra("chat_id", 0)
                    if (intentChatId == chatId) {
                        showProgress(false)
                        showShortSnackbar(R.string.chat_info_updated)
                        setResult(RESULT_OK)
                        finish()
                    }
                }
                "ACTION_MEDIATOR_ERROR" -> {
                    val operation = intent.getStringExtra("operation")
                    val error = intent.getStringExtra("error")

                    if (operation == "create_chat") {
                        showProgress(false)
                        val message = error ?: getString(R.string.failed_to_create_chat)
                        showSnackbar(message)
                    } else if (operation == "update_chat_info") {
                        showProgress(false)
                        val message = error ?: getString(R.string.failed_to_update_chat_info)
                        showSnackbar(message)
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_group_chat_edit)

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        // Determine mode
        mode = intent.getIntExtra(EXTRA_MODE, MODE_CREATE)
        chatId = intent.getLongExtra(EXTRA_CHAT_ID, 0)
        isChannel = if (mode == MODE_EDIT) {
            getMimir().getGroupChat(chatId)?.isChannel ?: false
        } else {
            intent.getBooleanExtra(EXTRA_CHANNEL, false)
        }

        setupViews()
        setupListeners()
        registerBroadcastReceivers()

        // Configure UI based on mode
        if (mode == MODE_EDIT) {
            setupEditMode()
        } else {
            setupCreateMode()
        }
    }

    private fun setupCreateMode() {
        if (isChannel) {
            supportActionBar?.title = getString(R.string.create_new_channel)
            actionButton.text = getString(R.string.create_channel)
            infoText.text = getString(R.string.create_channel_info)
            applyChannelLabels()
        } else {
            supportActionBar?.title = getString(R.string.create_new_chat)
            actionButton.text = getString(R.string.create_chat)
            infoText.text = getString(R.string.create_chat_info)
            findViewById<SwitchCompat>(R.id.public_chat_switch).text =
                getString(R.string.group_public_label)
            findViewById<AppCompatTextView>(R.id.public_chat_hint).text =
                getString(R.string.group_public_hint)
        }
        // Both kinds can be public, and the choice is only offered here: the
        // mediator fixes a chat's kind at creation and has no command to
        // change it afterwards.
        findViewById<View>(R.id.chat_visibility).visibility = View.VISIBLE
        setupMediatorPicker()
    }

    /** Swap the group wording for channel wording on the shared form. */
    private fun applyChannelLabels() {
        if (avatarBitmap == null) avatarImage.setImageResource(R.drawable.ic_bullhorn_outline)
        nameEdit.hint = getString(R.string.channel_name_hint)
        descriptionEdit.hint = getString(R.string.channel_description_hint)
        findViewById<AppCompatTextView>(R.id.name_label)?.text = getString(R.string.channel_name)
        findViewById<AppCompatTextView>(R.id.description_label)?.text = getString(R.string.channel_description)
    }

    /**
     * Offer a choice of mediator, defaulting to the one flagged default in
     * settings. Stays hidden unless there are at least two to choose between —
     * a one-option spinner is noise, and that is the common case.
     */
    private fun setupMediatorPicker() {
        mediatorChoices = getMimir().getMediators()
        if (mediatorChoices.size < 2) return

        // Naming a mediator is optional, so fall back to a key prefix rather
        // than a row of identical "Unnamed mediator" entries.
        val labels = mediatorChoices.map { m ->
            m.name.ifEmpty { Hex.toHexString(m.pubkey).take(8).uppercase() }
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)

        val spinner = findViewById<Spinner>(R.id.mediator_spinner)
        spinner.adapter = adapter
        // getMediators() sorts the default first, so index 0 is the right
        // pre-selection; find it explicitly rather than relying on that.
        spinner.setSelection(mediatorChoices.indexOfFirst { it.isDefault }.coerceAtLeast(0))
        findViewById<View>(R.id.mediator_picker).visibility = View.VISIBLE
    }

    /**
     * Mediator the new chat should be created on: whatever the picker shows,
     * or the stored default when the picker is hidden.
     */
    private fun selectedMediator(): ByteArray? {
        if (mediatorChoices.size >= 2) {
            val index = findViewById<Spinner>(R.id.mediator_spinner).selectedItemPosition
            mediatorChoices.getOrNull(index)?.let { return it.pubkey }
        }
        return getMimir().getDefaultMediator()
    }

    private fun setupEditMode() {
        if (isChannel) applyChannelLabels()
        supportActionBar?.title =
            if (isChannel) getString(R.string.edit_channel_info) else getString(R.string.edit_group_info)
        actionButton.text = getString(R.string.save_changes)
        infoText.text = getString(R.string.edit_chat_info)

        // Load existing data
        originalName = intent.getStringExtra(EXTRA_CHAT_NAME) ?: ""
        originalDescription = intent.getStringExtra(EXTRA_CHAT_DESCRIPTION) ?: ""

        // Pre-fill fields
        nameEdit.setText(originalName)
        descriptionEdit.setText(originalDescription)

        // Load avatar from database
        val chatInfo = getMimir().getGroupChat(chatId)
        if (chatInfo?.avatar != null && chatInfo.avatar.isNotEmpty()) {
            val avatar = loadRoundedAvatar(this, chatInfo.avatar, 128, 8)
            avatarImage.setImageDrawable(avatar)
            avatarImage.setPadding(0, 0, 0, 0)
        }

        updateCounters()
    }

    private fun registerBroadcastReceivers() {
        val filter = IntentFilter().apply {
            addAction("ACTION_MEDIATOR_CHAT_CREATED")
            addAction("ACTION_MEDIATOR_CHAT_INFO_UPDATED")
            addAction("ACTION_MEDIATOR_ERROR")
        }
        LocalBroadcastManager.getInstance(this).registerReceiver(mediatorReceiver, filter)
    }

    private fun setupViews() {
        avatarImage = findViewById(R.id.avatar_image)
        nameEdit = findViewById(R.id.name_edit)
        descriptionEdit = findViewById(R.id.description_edit)
        nameCounter = findViewById(R.id.name_counter)
        descriptionCounter = findViewById(R.id.description_counter)
        actionButton = findViewById(R.id.action_button)
        progressOverlay = findViewById(R.id.progress_overlay)
        progressText = findViewById(R.id.progress_text)
        infoText = findViewById(R.id.info_text)

        // Initialize counters
        updateCounters()
    }

    private fun setupListeners() {
        // Avatar selection
        findViewById<View>(R.id.avatar_edit_icon).setOnClickListener {
            pickImageLauncher.launch("image/*")
        }

        avatarImage.setOnClickListener {
            pickImageLauncher.launch("image/*")
        }

        // Text change listeners for character counters
        nameEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateCounters()
            }
        })

        descriptionEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateCounters()
            }
        })

        // Action button
        actionButton.setOnClickListener {
            if (mode == MODE_CREATE) {
                validateAndCreateChat()
            } else {
                validateAndUpdateChat()
            }
        }
    }

    private fun updateCounters() {
        val nameLength = nameEdit.text?.length ?: 0
        val descLength = descriptionEdit.text?.length ?: 0

        nameCounter.text = "$nameLength/$MAX_NAME_LENGTH"
        descriptionCounter.text = "$descLength/$MAX_DESCRIPTION_LENGTH"
    }

    private fun handleAvatarSelection(uri: Uri) {
        try {
            val bitmap = loadSquareAvatar(this.applicationContext, uri, 256)

            if (bitmap == null) {
                showShortSnackbar(R.string.error_loading_image)
                return
            }

            val compressed = compressBitmap(bitmap, MAX_AVATAR_SIZE)

            if (compressed.size > MAX_AVATAR_SIZE) {
                showShortSnackbar(R.string.avatar_too_large)
                return
            }

            avatarBitmap = bitmap
            avatarBytes = compressed
            avatarChanged = true
            val rounded = loadRoundedBitmap(this, compressed, 120, 8)
            avatarImage.setImageDrawable(rounded)
            avatarImage.setPadding(0, 0, 0, 0)

            Log.i(TAG, "Avatar selected: ${compressed.size} bytes")

        } catch (e: Exception) {
            Log.e(TAG, "Error loading avatar", e)
            showShortSnackbar(R.string.error_loading_image)
        }
    }

    private fun compressBitmap(bitmap: Bitmap, maxSize: Int): ByteArray {
        var quality = 90
        var compressed: ByteArray

        do {
            val stream = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
            compressed = stream.toByteArray()
            quality -= 5
        } while (compressed.size > maxSize && quality > 30)

        return compressed
    }

    private fun validateAndCreateChat() {
        val name = nameEdit.text.toString().trim()
        val description = descriptionEdit.text.toString().trim()

        // Validate name
        if (name.isEmpty()) {
            showShortSnackbar(R.string.group_name_required)
            nameEdit.requestFocus()
            return
        }

        if (name.length > MAX_NAME_LENGTH) {
            showShortSnackbar(R.string.group_name_too_long)
            nameEdit.requestFocus()
            return
        }

        // Validate description
        if (description.length > MAX_DESCRIPTION_LENGTH) {
            showShortSnackbar(R.string.group_description_too_long)
            descriptionEdit.requestFocus()
            return
        }

        // Proceed with chat creation
        createChat(name, description, avatarBytes)
    }

    private fun validateAndUpdateChat() {
        val name = nameEdit.text.toString().trim()
        val description = descriptionEdit.text.toString().trim()

        // Validate name
        if (name.isEmpty()) {
            showShortSnackbar(R.string.group_name_required)
            nameEdit.requestFocus()
            return
        }

        if (name.length > MAX_NAME_LENGTH) {
            showShortSnackbar(R.string.group_name_too_long)
            nameEdit.requestFocus()
            return
        }

        // Validate description
        if (description.length > MAX_DESCRIPTION_LENGTH) {
            showShortSnackbar(R.string.group_description_too_long)
            descriptionEdit.requestFocus()
            return
        }

        // Check what has changed
        val nameChanged = name != originalName
        val descriptionChanged = description != originalDescription

        if (!nameChanged && !descriptionChanged && !avatarChanged) {
            showShortSnackbar(R.string.no_changes_made)
            return
        }

        // Proceed with chat update (only send changed fields)
        updateChat(
            name = if (nameChanged) name else null,
            description = if (descriptionChanged) description else null,
            avatar = if (avatarChanged) avatarBytes else null
        )
    }

    private fun createChat(name: String, description: String, avatar: ByteArray?) {
        showProgress(true)
        updateProgressText(R.string.creating_chat)

        // Send intent to ConnectionService to create chat
        val intent = Intent(this, ConnectionService::class.java)
        intent.putExtra("command", "mediator_create_chat")
        intent.putExtra("name", name)
        intent.putExtra("description", description)
        intent.putExtra("channel", isChannel)
        intent.putExtra("public", findViewById<SwitchCompat>(R.id.public_chat_switch).isChecked)
        selectedMediator()?.let { intent.putExtra("mediator_pubkey", it) }
        avatar?.let { intent.putExtra("avatar", it) }
        startService(intent)

        Log.i(TAG, "Sent create chat request to ConnectionService")
    }

    private fun updateChat(name: String?, description: String?, avatar: ByteArray?) {
        showProgress(true)
        updateProgressText(R.string.saving_changes)

        // Send intent to ConnectionService to update chat info
        val intent = Intent(this, ConnectionService::class.java)
        intent.putExtra("command", "mediator_update_chat_info")
        intent.putExtra("chat_id", chatId)
        name?.let { intent.putExtra("name", it) }
        description?.let { intent.putExtra("description", it) }
        avatar?.let { intent.putExtra("avatar", it) }
        startService(intent)

        Log.i(TAG, "Sent update chat info request to ConnectionService")
    }

    private fun showProgress(show: Boolean) {
        mainHandler.post {
            progressOverlay.visibility = if (show) View.VISIBLE else View.GONE
            actionButton.isEnabled = !show
        }
    }

    private fun updateProgressText(resId: Int) {
        mainHandler.post {
            progressText.setText(resId)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(mediatorReceiver)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                onBackPressed()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }
}
