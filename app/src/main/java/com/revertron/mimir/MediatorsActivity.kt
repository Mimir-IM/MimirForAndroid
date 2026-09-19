package com.revertron.mimir

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.PopupMenu
import androidx.appcompat.widget.AppCompatEditText
import androidx.appcompat.widget.Toolbar
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import com.revertron.mimir.ui.MediatorAdapter
import com.revertron.mimir.ui.MediatorRow
import org.bouncycastle.util.encoders.Hex
import uniffi.mimir.StoredMediator

/**
 * Manage the mediators this account uses: the servers that host group chats.
 *
 * One of them carries the "default" flag and is where [MimirApp.createGroup]
 * puts new chats. A mediator that still hosts chats cannot be removed —
 * dropping it would leave those chats with no server to dial.
 *
 * Pending invitations (a contact telling us an invite is waiting on a mediator
 * we don't use) are listed above the registered ones. Accepting one connects to
 * that mediator, which then pushes the real invite through the normal path.
 */
class MediatorsActivity : BaseActivity() {

    private val rows = mutableListOf<MediatorRow>()
    private lateinit var adapter: MediatorAdapter

    /** Registered mediators, indexed for the popup menu's lookups. */
    private var mediators = listOf<StoredMediator>()

    /** Any mediator connecting or dropping changes a dot; just reload. */
    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mediators)

        val toolbar: Toolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { onBackPressed() }

        adapter = MediatorAdapter(rows) { position, view -> onRowClicked(position, view) }
        val recycler: RecyclerView = findViewById(R.id.recycler)
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter
        recycler.addItemDecoration(DividerItemDecoration(baseContext, RecyclerView.VERTICAL))

        LocalBroadcastManager.getInstance(this).registerReceiver(
            statusReceiver,
            IntentFilter().apply {
                addAction("ACTION_MEDIATOR_CONNECTED")
                addAction("ACTION_MEDIATOR_DISCONNECTED")
                addAction("ACTION_MEDIATOR_INVITATION")
            }
        )
        refresh()

        // Opened from the invitation notification: go straight to the decision.
        intent.getByteArrayExtra("invitation_pubkey")?.let { confirmInvitation(it) }
    }

    override fun onDestroy() {
        LocalBroadcastManager.getInstance(this).unregisterReceiver(statusReceiver)
        super.onDestroy()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_mediators_toolbar, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_add_mediator -> { showAddDialog(); true }
            android.R.id.home -> { onBackPressed(); true }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.hold_still, R.anim.slide_out_right)
    }

    private fun refresh() {
        val app = getMimir()
        val connected = App.app.connectedMediators
        mediators = app.getMediators()

        rows.clear()
        // Invitations first — they are the only rows that need a decision.
        app.getMediatorInvitations().mapTo(rows) { invitation ->
            MediatorRow(
                pubkey = invitation.mediatorPubkey,
                title = getString(R.string.mediator_invitation),
                subtitle = getString(R.string.mediator_invitation_row, displayName(invitation.fromPubkey)),
                connected = false,
                isInvitation = true,
            )
        }
        mediators.mapTo(rows) { m ->
            val chats = getString(R.string.mediator_chats, m.chatCount)
            MediatorRow(
                pubkey = m.pubkey,
                title = m.name.ifEmpty { getString(R.string.mediator_unnamed) },
                subtitle = if (m.isDefault) "$chats · ${getString(R.string.mediator_default_badge)}" else chats,
                connected = connected.contains(Hex.toHexString(m.pubkey).uppercase()),
                isInvitation = false,
            )
        }
        adapter.notifyDataSetChanged()
    }

    private fun onRowClicked(position: Int, anchor: View) {
        if (position !in rows.indices) return
        val row = rows[position]
        if (row.isInvitation) confirmInvitation(row.pubkey) else showPopupMenu(row.pubkey, anchor)
    }

    /** Contact name for `pubkey`, falling back to a short hex prefix. */
    private fun displayName(pubkey: ByteArray): String =
        getMimir().getContactByPubkey(pubkey)?.name?.takeIf { it.isNotEmpty() }
            ?: Hex.toHexString(pubkey).take(8).uppercase()

    private fun confirmInvitation(mediatorPubkey: ByteArray) {
        val invitation = getMimir().getMediatorInvitations()
            .firstOrNull { it.mediatorPubkey.contentEquals(mediatorPubkey) } ?: return
        AlertDialog.Builder(ContextThemeWrapper(this, R.style.MimirDialog))
            .setTitle(R.string.mediator_invitation)
            .setMessage(
                getString(
                    R.string.mediator_invitation_message,
                    displayName(invitation.fromPubkey),
                    Hex.toHexString(mediatorPubkey).uppercase()
                )
            )
            .setPositiveButton(R.string.mediator_connect) { _, _ ->
                runCatching { getMimir().acceptMediatorInvitation(mediatorPubkey) }
                    .onFailure { snack(it.message) }
                refresh()
            }
            .setNegativeButton(R.string.menu_delete) { _, _ ->
                runCatching { getMimir().declineMediatorInvitation(mediatorPubkey) }
                    .onSuccess { snack(getString(R.string.mediator_invitation_declined)) }
                    .onFailure { snack(it.message) }
                refresh()
            }
            .setNeutralButton(R.string.cancel, null)
            .show()
    }

    private fun showPopupMenu(pubkey: ByteArray, anchor: View) {
        val mediator = mediators.firstOrNull { it.pubkey.contentEquals(pubkey) } ?: return
        val popup = PopupMenu(this, anchor, Gravity.CENTER_HORIZONTAL)
        popup.inflate(R.menu.menu_context_mediator)
        // The default mediator is already the default; offering it again is noise.
        popup.menu.findItem(R.id.set_default_mediator).isVisible = !mediator.isDefault
        popup.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.set_default_mediator -> {
                    runCatching { getMimir().setDefaultMediator(pubkey) }.onFailure { snack(it.message) }
                    refresh()
                    true
                }
                R.id.rename_mediator -> { showRenameDialog(pubkey, mediator.name); true }
                R.id.copy_mediator -> {
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(
                        ClipData.newPlainText("Mediator pubkey", Hex.toHexString(pubkey).uppercase())
                    )
                    snack(getString(R.string.copied_to_clipboard))
                    true
                }
                R.id.delete_mediator -> { confirmDelete(pubkey, mediator.chatCount); true }
                else -> false
            }
        }
        popup.show()
    }

    private fun showAddDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.add_mediator_dialog, null)
        val pubkeyField = view.findViewById<AppCompatEditText>(R.id.mediator_pubkey)
        val nameField = view.findViewById<AppCompatEditText>(R.id.mediator_name)
        AlertDialog.Builder(ContextThemeWrapper(this, R.style.MimirDialog))
            .setTitle(R.string.add_mediator)
            .setView(view)
            .setIcon(R.drawable.ic_plus_network_outline)
            .setPositiveButton(R.string.add_button) { _, _ ->
                val pubkey = parsePubkey(pubkeyField.text.toString())
                if (pubkey == null) {
                    snack(getString(R.string.mediator_invalid_pubkey))
                    return@setPositiveButton
                }
                // addMediator also starts dialing, so the dot can go green
                // without restarting the app.
                runCatching { getMimir().addMediator(pubkey, nameField.text.toString().trim()) }
                    .onSuccess { snack(getString(R.string.mediator_added)) }
                    .onFailure { snack(it.message) }
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showRenameDialog(pubkey: ByteArray, currentName: String) {
        val view = LayoutInflater.from(this).inflate(R.layout.add_mediator_dialog, null)
        val pubkeyField = view.findViewById<AppCompatEditText>(R.id.mediator_pubkey)
        val nameField = view.findViewById<AppCompatEditText>(R.id.mediator_name)
        // The key identifies the row being renamed — show it, but it is not editable.
        pubkeyField.setText(Hex.toHexString(pubkey).uppercase())
        pubkeyField.isEnabled = false
        nameField.setText(currentName)
        AlertDialog.Builder(ContextThemeWrapper(this, R.style.MimirDialog))
            .setTitle(R.string.rename_mediator)
            .setView(view)
            .setPositiveButton(R.string.save) { _, _ ->
                runCatching { getMimir().renameMediator(pubkey, nameField.text.toString().trim()) }
                    .onFailure { snack(it.message) }
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmDelete(pubkey: ByteArray, chatCount: Int) {
        // Rust refuses this too; checking here lets us explain why instead of
        // surfacing an error string after the fact.
        if (chatCount > 0) {
            snack(getString(R.string.mediator_has_chats, chatCount))
            return
        }
        AlertDialog.Builder(ContextThemeWrapper(this, R.style.MimirDialog))
            .setTitle(R.string.menu_delete)
            .setMessage(R.string.mediator_delete_confirm)
            .setPositiveButton(R.string.menu_delete) { _, _ ->
                runCatching { getMimir().deleteMediator(pubkey) }.onFailure { snack(it.message) }
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 64 hex chars → 32 bytes, or null if the text is not a valid key. */
    private fun parsePubkey(text: String): ByteArray? {
        val hex = text.trim()
        if (hex.length != 64 || !hex.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) return null
        return runCatching { Hex.decode(hex) }.getOrNull()?.takeIf { it.size == 32 }
    }

    /**
     * Report an outcome to the user.
     *
     * A Snackbar rather than a Toast because several of these strings — "this
     * mediator still hosts N chats", "the key must be 64 hex characters" — are
     * longer than the two lines a Toast renders, and were being cut off.
     *
     * TODO: the rest of the app still reports outcomes with Toasts; this wants
     *  unifying on one mechanism app-wide rather than screen by screen.
     */
    private fun snack(message: String?) {
        Snackbar.make(
            findViewById(android.R.id.content), message ?: return, Snackbar.LENGTH_LONG
        ).show()
    }
}
