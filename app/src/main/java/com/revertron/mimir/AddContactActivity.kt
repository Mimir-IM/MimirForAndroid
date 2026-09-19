package com.revertron.mimir

import android.content.Intent
import android.os.Bundle
import android.view.MenuItem
import androidx.appcompat.widget.AppCompatEditText
import androidx.appcompat.widget.Toolbar
import com.google.android.material.button.MaterialButton
import org.bouncycastle.util.encoders.Hex

class AddContactActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_add_contact)

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.add_contact)

        val nameField = findViewById<AppCompatEditText>(R.id.contact_name)
        val pubkeyField = findViewById<AppCompatEditText>(R.id.contact_pubkey)
        val messageField = findViewById<AppCompatEditText>(R.id.contact_message)

        // Pre-fill pubkey if passed via intent (e.g. from QR scan or deep link)
        intent.getStringExtra("pubkey")?.let { pubkeyField.setText(it) }
        intent.getStringExtra("name")?.let { nameField.setText(it) }

        findViewById<MaterialButton>(R.id.btn_add).setOnClickListener {
            val name = nameField.text.toString().trim()
            val pubKeyString = pubkeyField.text.toString().trim()
            val message = messageField.text.toString().trim()

            if (!validPublicKey(pubKeyString)) {
                showSnackbar(R.string.wrong_public_key)
                return@setOnClickListener
            }
            if (name.isEmpty()) {
                showSnackbar(R.string.empty_name)
                return@setOnClickListener
            }

            val pubkey = Hex.decode(pubKeyString)

            // Check if it's our own key
            val myPubkey = getMimir().getAccount(1)?.pubkey ?: ByteArray(0)
            if (pubkey.contentEquals(myPubkey)) {
                showSnackbar(R.string.you_cant_add_yourself)
                return@setOnClickListener
            }

            // Check if contact already exists
            val existingId = getMimir().getContactId(pubkey)
            if (existingId > 0) {
                showSnackbar(R.string.contact_already_added)
                return@setOnClickListener
            }

            getMimir().addContact(pubkey, name)

            // Send a contact request so the other side can add us back
            val intent = Intent(this, ConnectionService::class.java).apply {
                putExtra("command", "send_contact_request")
                putExtra("pubkey", pubkey)
                putExtra("message", message)
            }
            startService(intent)

            showToastBeforeFinish(R.string.contact_added)
            finish()
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> { finish(); true }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.hold_still, R.anim.slide_out_right)
    }
}
