package com.revertron.mimir

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MenuItem
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.AppCompatTextView
import androidx.appcompat.widget.Toolbar
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import org.bouncycastle.util.encoders.Hex
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Confirmation step for a public-chat invite link — a public channel or a
 * public group. The two differ only in wording and in which call does the
 * join: a group joiner becomes a full member who may post, a channel joiner
 * a read-only subscriber.
 *
 * Joining registers us on the link's mediator, which shows that operator our
 * public key and address — the same exposure the app asks about before
 * accepting an unfamiliar mediator elsewhere. So a link never joins silently.
 *
 * The link carries only a mediator, a chat id and a key, so the chat's name
 * is looked up from the mediator before the user is asked to commit. That
 * lookup already reveals our key to the operator, which joining would do
 * anyway; it creates no membership and stores nothing.
 */
class ChannelJoinActivity : BaseActivity() {

    companion object {
        const val TAG = "ChannelJoinActivity"
        const val EXTRA_MEDIATOR_PUBKEY = "mediator_pubkey"
        const val EXTRA_CHAT_ID = "chat_id"
        const val EXTRA_SHARED_KEY = "shared_key"

        /** The link pointed at a group rather than a channel. */
        const val EXTRA_IS_GROUP = "is_group"

        /** Lookup retries while the connection service is still coming up. */
        private const val LOOKUP_ATTEMPTS = 6
        private const val LOOKUP_RETRY_MS = 2000L
    }

    /** Guards against two lookups racing when a broadcast lands mid-retry. */
    private val lookupRunning = AtomicBoolean(false)
    private var resolved = false

    /**
     * A link tapped from a cold start beats the connection service onto the
     * network. Rather than poll for half a minute, wait for the service to say
     * it reached a mediator and look up again then.
     */
    private val mediatorReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == "ACTION_MEDIATOR_CONNECTED" && !resolved) {
                lookUpChannel()
            }
        }
    }

    private lateinit var progressOverlay: FrameLayout
    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediatorPubkey: ByteArray = ByteArray(0)
    private var chatId: Long = 0
    private var sharedKey: ByteArray = ByteArray(0)
    private var isGroup: Boolean = false

    /** Name from the preview lookup; empty until it lands. */
    private var channelName: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_channel_join)

        setSupportActionBar(findViewById<Toolbar>(R.id.toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        mediatorPubkey = intent.getByteArrayExtra(EXTRA_MEDIATOR_PUBKEY) ?: ByteArray(0)
        chatId = intent.getLongExtra(EXTRA_CHAT_ID, 0)
        sharedKey = intent.getByteArrayExtra(EXTRA_SHARED_KEY) ?: ByteArray(0)
        isGroup = intent.getBooleanExtra(EXTRA_IS_GROUP, false)

        if (mediatorPubkey.size != 32 || chatId == 0L || sharedKey.size != 32) {
            showShortSnackbar(if (isGroup) R.string.group_invalid_link else R.string.channel_invalid_link)
            finish()
            return
        }

        if (isGroup) applyGroupLabels()

        progressOverlay = findViewById(R.id.progress_overlay)
        findViewById<AppCompatTextView>(R.id.mediator_line).text =
            getString(R.string.channel_join_mediator, Hex.toHexString(mediatorPubkey).take(8).uppercase())
        findViewById<AppCompatButton>(R.id.join_button).setOnClickListener { join() }

        LocalBroadcastManager.getInstance(this).registerReceiver(
            mediatorReceiver, IntentFilter("ACTION_MEDIATOR_CONNECTED")
        )
        lookUpChannel()
    }

    override fun onDestroy() {
        super.onDestroy()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(mediatorReceiver)
    }

    /** Swap the channel wording on the shared confirm screen for group wording. */
    private fun applyGroupLabels() {
        supportActionBar?.title = getString(R.string.group_join_title)
        findViewById<AppCompatImageView>(R.id.avatar).setImageResource(R.drawable.ic_account_multiple_outline)
        findViewById<AppCompatTextView>(R.id.lookup_status).text = getString(R.string.group_looking_up)
        findViewById<AppCompatTextView>(R.id.join_prompt).text = getString(R.string.group_join_prompt)
        findViewById<AppCompatTextView>(R.id.warning_text).text = getString(R.string.group_join_warning)
        findViewById<AppCompatButton>(R.id.join_button).text = getString(R.string.group_join_action)
        findViewById<AppCompatTextView>(R.id.progress_text).text = getString(R.string.group_joining)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    /**
     * Ask the mediator what this channel is. Failure is not fatal — the user
     * can still subscribe from the link alone, they just do it blind.
     *
     * A link tapped from a cold start beats the connection service to the
     * network, so a "no mediator" answer means "not yet", not "never" — it is
     * worth a few retries before showing the blind-subscribe fallback.
     */
    private fun lookUpChannel() {
        if (resolved || !lookupRunning.compareAndSet(false, true)) return
        Thread {
            var lastError: String? = null
            for (attempt in 0 until LOOKUP_ATTEMPTS) {
                try {
                    val info = if (isGroup) getMimir().previewPublicGroup(mediatorPubkey, chatId)
                               else getMimir().previewPublicChannel(mediatorPubkey, chatId)
                    resolved = true
                    lookupRunning.set(false)
                    mainHandler.post { showChannel(info) }
                    return@Thread
                } catch (e: Exception) {
                    lastError = e.message
                    if (!isTransient(e.message)) break
                    Thread.sleep(LOOKUP_RETRY_MS)
                }
            }
            lookupRunning.set(false)
            Log.w(TAG, "preview failed: $lastError")
            mainHandler.post {
                if (!resolved) {
                    findViewById<AppCompatTextView>(R.id.lookup_status).text =
                        getString(if (isGroup) R.string.group_lookup_failed else R.string.channel_lookup_failed)
                }
            }
        }.start()
    }

    /** True for errors that mean "the network is not up yet", not "no". */
    private fun isTransient(message: String?): Boolean {
        val m = message.orEmpty()
        return m.contains("no mediator") || m.contains("timed out") || m.contains("Connection")
    }

    private fun showChannel(info: uniffi.mimir.ChannelInfo) {
        channelName = info.name
        findViewById<View>(R.id.lookup_status).visibility = View.GONE

        findViewById<AppCompatTextView>(R.id.channel_name).apply {
            text = info.name
            visibility = if (info.name.isEmpty()) View.GONE else View.VISIBLE
        }
        findViewById<AppCompatTextView>(R.id.channel_description).apply {
            text = info.description
            visibility = if (info.description.isEmpty()) View.GONE else View.VISIBLE
        }
        findViewById<AppCompatTextView>(R.id.subscriber_count).apply {
            text = getString(
                if (isGroup) R.string.members_only else R.string.channel_subscriber_count,
                info.subscribers.toInt(),
            )
            visibility = View.VISIBLE
        }

        val avatarBytes = info.avatar
        if (avatarBytes != null && avatarBytes.isNotEmpty()) {
            val bitmap = BitmapFactory.decodeByteArray(avatarBytes, 0, avatarBytes.size)
            if (bitmap != null) {
                val view = findViewById<AppCompatImageView>(R.id.avatar)
                val drawable = RoundedBitmapDrawableFactory.create(resources, bitmap)
                drawable.cornerRadius = 16f * resources.displayMetrics.density
                view.setPadding(0, 0, 0, 0)
                view.setImageDrawable(drawable)
            }
        }
    }

    private fun join() {
        progressOverlay.visibility = View.VISIBLE
        Thread {
            try {
                val joined = if (isGroup) getMimir().joinPublicGroup(mediatorPubkey, chatId, sharedKey)
                             else getMimir().joinPublicChannel(mediatorPubkey, chatId, sharedKey)
                val name = getMimir().getGroupChat(joined)?.name ?: channelName
                mainHandler.post {
                    progressOverlay.visibility = View.GONE
                    startActivity(
                        Intent(this, GroupChatActivity::class.java)
                            .putExtra(GroupChatActivity.EXTRA_CHAT_ID, joined)
                            .putExtra(GroupChatActivity.EXTRA_CHAT_NAME, name),
                        animFromRight.toBundle(),
                    )
                    finish()
                }
            } catch (e: Exception) {
                Log.e(TAG, "join failed: ${e.message}", e)
                mainHandler.post {
                    progressOverlay.visibility = View.GONE
                    showSnackbar(e.message ?: getString(
                        if (isGroup) R.string.group_join_failed else R.string.channel_join_failed
                    ))
                }
            }
        }.start()
    }
}
