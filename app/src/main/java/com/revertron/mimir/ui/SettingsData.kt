package com.revertron.mimir.ui

import android.content.Context
import androidx.preference.PreferenceManager
import com.revertron.mimir.R

object SettingsData {

    const val KEY_AUTO_UPDATES = "auto-updates"
    const val KEY_IMAGES_FORMAT = "images-format"
    const val KEY_IMAGES_QUALITY = "images-quality"
    const val KEY_MESSAGE_FONT_SIZE = "message-font-size"
    const val KEY_CONTACT_REQUESTS_FROM = "contact-requests-from"
    const val KEY_AUTO_DOWNLOAD_CONTACTS = "auto-download-contacts"
    const val KEY_AUTO_DOWNLOAD_OTHERS = "auto-download-others"
    const val KEY_AUTO_DOWNLOAD_GROUPS = "auto-download-groups"
    const val KEY_VOICE_QUALITY = "voice-quality"
    const val KEY_FILE_SERVER_PUBKEY = "file-server-pubkey"
    const val KEY_CALL_MEDIATOR_PUBKEY = "call-mediator-pubkey"
    const val KEY_CLIENT_PRIORITY = "client-priority"
    const val DEFAULT_CLIENT_PRIORITY = 1

    // Auto-download size caps in bytes, stored as strings because the radio
    // dialog persists its option values verbatim. "0" = never, "-1" = always,
    // positive = download only files up to that size. Strangers default to
    // never; contacts and groups to 10 MB.
    //
    // 10 MB rather than 5: a 60 s video message is the largest thing a contact
    // can routinely send, and it lands near 5 MB — close enough to a 5 MB cap
    // that a long take could silently fall back to a download button, which is
    // the exact complaint this all started from. These only apply to users who
    // never opened the dialog: a selection persists its own key, and
    // getString() falls back to the default only when the key is absent, so
    // changing them cannot override anyone's explicit choice.
    const val DEFAULT_AUTO_DOWNLOAD_CONTACTS = "10485760"
    const val DEFAULT_AUTO_DOWNLOAD_OTHERS = "0"
    const val DEFAULT_AUTO_DOWNLOAD_GROUPS = "10485760"

    /**
     * The three auto-download caps in bytes, ordered as
     * `MimirApp.setAutoDownload(contacts, others, groups)` takes them.
     */
    fun autoDownloadCaps(context: Context): Triple<Long, Long, Long> {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        fun cap(key: String, default: String) =
            (sp.getString(key, default) ?: default).toLongOrNull() ?: default.toLong()
        return Triple(
            cap(KEY_AUTO_DOWNLOAD_CONTACTS, DEFAULT_AUTO_DOWNLOAD_CONTACTS),
            cap(KEY_AUTO_DOWNLOAD_OTHERS, DEFAULT_AUTO_DOWNLOAD_OTHERS),
            cap(KEY_AUTO_DOWNLOAD_GROUPS, DEFAULT_AUTO_DOWNLOAD_GROUPS),
        )
    }

    fun create(context: Context): List<SettingsAdapter.Item> {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)

        return listOf(
            SettingsAdapter.Item(
                id = R.string.receive_settings,
                titleRes = R.string.receive_settings,
                descriptionRes = R.string.receive_settings_desc,
                isSwitch = false,
                checked = false
            ),

            SettingsAdapter.Item(
                id = R.string.resize_big_pics,
                titleRes = R.string.resize_big_pics,
                descriptionRes = R.string.resize_big_pics_desc,
                isSwitch = false,
                checked = false
            ),

            SettingsAdapter.Item(
                id = R.string.client_priority,
                titleRes = R.string.client_priority,
                descriptionRes = R.string.client_priority_desc,
                isSwitch = false,
                checked = false
            ),

            SettingsAdapter.Item(
                id = R.string.voice_message_quality,
                titleRes = R.string.voice_message_quality,
                descriptionRes = R.string.voice_message_quality_desc,
                isSwitch = false,
                checked = false
            ),

            SettingsAdapter.Item(
                id = R.string.message_font_size,
                titleRes = R.string.message_font_size,
                descriptionRes = R.string.message_font_size_desc,
                isSwitch = false,
                checked = false
            ),

            SettingsAdapter.Item(
                id = R.string.backup_and_restore,
                titleRes = R.string.backup_and_restore,
                descriptionRes = R.string.backup_and_restore_desc,
                isSwitch = false,
                checked = false
            ),

            SettingsAdapter.Item(
                id = R.string.manage_files,
                titleRes = R.string.manage_files,
                descriptionRes = R.string.manage_files_desc,
                isSwitch = false,
                checked = false
            ),

            SettingsAdapter.Item(
                id = R.string.automatic_updates_checking,
                titleRes = R.string.automatic_updates_checking,
                descriptionRes = R.string.automatic_updates_checking_desc,
                isSwitch = true,
                checked = sp.getBoolean(KEY_AUTO_UPDATES, true)
            ),

            SettingsAdapter.Item(
                id = R.string.check_for_updates,
                titleRes = R.string.check_for_updates,
                descriptionRes = R.string.check_for_updates_desc,
                isSwitch = false,
                checked = false
            ),

            SettingsAdapter.Item(
                id = R.string.advanced,
                titleRes = R.string.advanced,
                descriptionRes = R.string.advanced_desc,
                isSwitch = false,
                checked = false
            ),

            SettingsAdapter.Item(
                id = R.string.action_about,
                titleRes = R.string.action_about,
                descriptionRes = R.string.action_about_desc,
                isSwitch = false,
                checked = false
            )
        )
    }

    fun createReceiveSettings(context: Context): List<SettingsAdapter.Item> {
        return listOf(
            SettingsAdapter.Item(
                id = R.string.contact_requests_from,
                titleRes = R.string.contact_requests_from,
                descriptionRes = R.string.contact_requests_from_desc,
                isSwitch = false,
                checked = false
            ),

            SettingsAdapter.Item(
                id = R.string.auto_download_contacts,
                titleRes = R.string.auto_download_contacts,
                descriptionRes = R.string.auto_download_contacts_desc,
                isSwitch = false,
                checked = false
            ),

            SettingsAdapter.Item(
                id = R.string.auto_download_others,
                titleRes = R.string.auto_download_others,
                descriptionRes = R.string.auto_download_others_desc,
                isSwitch = false,
                checked = false
            ),

            SettingsAdapter.Item(
                id = R.string.auto_download_groups,
                titleRes = R.string.auto_download_groups,
                descriptionRes = R.string.auto_download_groups_desc,
                isSwitch = false,
                checked = false
            )
        )
    }
}