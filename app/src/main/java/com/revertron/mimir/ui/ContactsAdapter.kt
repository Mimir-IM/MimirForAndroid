package com.revertron.mimir.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PorterDuff
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.AppCompatTextView
import androidx.recyclerview.widget.RecyclerView
import com.revertron.mimir.*
import uniffi.mimir.StoredDraft
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.*

class ContactsAdapter(
    private var dataSet: List<ChatListItem>,
    private val onClick: View.OnClickListener,
    private val onLongClick: View.OnLongClickListener?
): RecyclerView.Adapter<ContactsAdapter.ViewHolder>() {

    private val timeFormatter = SimpleDateFormat.getTimeInstance(DateFormat.SHORT)
    private val dateFormatter = SimpleDateFormat.getDateInstance(DateFormat.SHORT)

    class ViewHolder(view: View): RecyclerView.ViewHolder(view) {
        val contactName: AppCompatTextView = view.findViewById(R.id.contact_name)
        val lastMessage: AppCompatTextView = view.findViewById(R.id.last_message)
        val lastMessageTime: AppCompatTextView = view.findViewById(R.id.last_message_time)
        val unreadCount: AppCompatTextView = view.findViewById(R.id.unread_count)
        val deliveredIcon: AppCompatImageView = view.findViewById(R.id.delivered_icon)
        val avatar: AppCompatImageView = view.findViewById(R.id.avatar)
        val groupChatIcon: AppCompatImageView = view.findViewById(R.id.group_chat_icon)
        val reactionsIndicator: AppCompatImageView = view.findViewById(R.id.reactions_indicator)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.contact_item, parent, false)
        view.setOnClickListener(onClick)
        onLongClick?.let {
            view.setOnLongClickListener(it)
        }
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = dataSet[position]

        // Set common fields
        holder.contactName.text = item.name.ifEmpty {
            holder.itemView.context.getString(R.string.unknown_nickname)
        }

        // Set last message time
        if (item.lastMessageTime > 0) {
            holder.lastMessageTime.visibility = View.VISIBLE
            val date = Date(item.lastMessageTime)
            val diff = Date().time - date.time
            if (diff > 86400 * 1000) {
                holder.lastMessageTime.text = dateFormatter.format(date)
            } else {
                holder.lastMessageTime.text = timeFormatter.format(date)
            }
        } else {
            holder.lastMessageTime.visibility = View.GONE
        }

        // Set unread count
        if (item.unreadCount > 0) {
            holder.unreadCount.text = item.unreadCount.toString()
            holder.unreadCount.visibility = View.VISIBLE
            holder.deliveredIcon.visibility = View.GONE
        } else {
            holder.unreadCount.visibility = View.GONE
        }

        // Set unseen reactions indicator
        holder.reactionsIndicator.visibility = if (item.unseenReactions > 0) View.VISIBLE else View.GONE

        // Handle specific item types
        when (item) {
            is ChatListItem.ContactItem -> bindContactItem(holder, item)
            is ChatListItem.GroupChatItem -> bindGroupChatItem(holder, item)
            is ChatListItem.SavedMessagesItem -> bindSavedMessagesItem(holder, item)
        }

        holder.itemView.tag = item
    }

    private fun bindContactItem(holder: ViewHolder, contact: ChatListItem.ContactItem) {
        // Hide group chat icon for regular contacts
        holder.groupChatIcon.visibility = View.GONE

        val context = holder.itemView.context

        // Subtitle priority: draft > pending/declined request > last message.
        // A contact we asked to connect with isn't a normal chat yet, so the
        // request state matters more than whatever was last said.
        if (contact.draft != null) {
            holder.lastMessage.text = buildDraftText(contact.draft, context)
        } else if (contact.requestStatus != ChatListItem.REQUEST_NONE) {
            holder.lastMessage.text = context.getString(
                if (contact.requestStatus == ChatListItem.REQUEST_DECLINED)
                    R.string.contact_request_declined_short
                else
                    R.string.contact_request_pending_short
            )
        } else {
            // Set last message
            val text = contact.lastMessageText
            if (text.isNullOrEmpty()) {
                holder.lastMessage.text = context.getString(R.string.empty_chat)
            } else {
                holder.lastMessage.text = text
            }
        }

        // A pending/declined request takes the unread-count slot: "?" while we
        // wait for an answer, "!" once it was declined.
        if (contact.requestStatus != ChatListItem.REQUEST_NONE) {
            holder.unreadCount.text =
                if (contact.requestStatus == ChatListItem.REQUEST_DECLINED) "!" else "?"
            holder.unreadCount.visibility = View.VISIBLE
        }

        // Delivered icon not available in the current data model
        holder.deliveredIcon.visibility = View.GONE

        // Set avatar
        if (contact.avatar != null) {
            holder.avatar.clearColorFilter()
            holder.avatar.setImageDrawable(contact.avatar)
        } else {
            holder.avatar.setImageResource(R.drawable.button_rounded_white)
            val avatarColor = getAvatarColor(contact.pubkey)
            holder.avatar.setColorFilter(avatarColor, PorterDuff.Mode.MULTIPLY)
        }
    }

    private fun bindGroupChatItem(holder: ViewHolder, groupChat: ChatListItem.GroupChatItem) {
        // Show group chat icon
        holder.groupChatIcon.visibility = View.VISIBLE

        // Check if there's a draft - show it instead of the last message
        if (groupChat.draft != null) {
            val draftText = buildDraftText(groupChat.draft, holder.itemView.context)
            holder.lastMessage.text = draftText
        } else {
            // Set last message (for group chats, we might want to show sender name in the future)
            holder.lastMessage.text = groupChat.lastMessageText ?: groupChat.description
        }

        // Group chats don't show delivered icon
        holder.deliveredIcon.visibility = View.GONE

        // Set avatar
        if (groupChat.avatar != null) {
            holder.avatar.clearColorFilter()
            holder.avatar.setImageDrawable(groupChat.avatar)
        } else {
            holder.avatar.setImageResource(R.drawable.button_rounded_white)
            // Use chat ID for color generation
            val avatarColor = getAvatarColor(groupChat.chatId.toString().toByteArray())
            holder.avatar.setColorFilter(avatarColor, PorterDuff.Mode.MULTIPLY)
        }
    }

    private fun bindSavedMessagesItem(holder: ViewHolder, savedMessages: ChatListItem.SavedMessagesItem) {
        // Hide group chat icon
        holder.groupChatIcon.visibility = View.GONE

        // Hide delivered icon
        holder.deliveredIcon.visibility = View.GONE

        // Check if there's a draft - show it instead of the last message
        if (savedMessages.draft != null) {
            val draftText = buildDraftText(savedMessages.draft, holder.itemView.context)
            holder.lastMessage.text = draftText
        } else {
            // Set last message or empty
            holder.lastMessage.text = savedMessages.lastMessageText ?: ""
        }

        // Set special icon (no color filter)
        holder.avatar.clearColorFilter()
        holder.avatar.setImageDrawable(savedMessages.avatar)
    }

    /**
     * Builds a SpannableString for displaying a draft with red "Draft:" prefix.
     */
    private fun buildDraftText(draft: StoredDraft, context: android.content.Context): SpannableString {
        // Build draft preview text
        val draftContent = when {
            !draft.text.isNullOrEmpty() && !draft.mediaUri.isNullOrEmpty() -> {
                // Both text and media
                when (draft.mediaType) {
                    1 -> "\uD83D\uDDBC\uFE0F ${draft.text}" // Image emoji
                    3 -> "\uD83D\uDCC4 ${draft.text}" // File emoji
                    else -> draft.text
                }
            }
            !draft.text.isNullOrEmpty() -> draft.text
            !draft.mediaUri.isNullOrEmpty() -> {
                when (draft.mediaType) {
                    1 -> "\uD83D\uDDBC\uFE0F ${context.getString(R.string.draft_image)}" // Image
                    3 -> "\uD83D\uDCC4 ${context.getString(R.string.draft_file)}" // File
                    else -> context.getString(R.string.draft_attachment)
                }
            }
            else -> ""
        }

        // Create "Draft: " prefix with red color
        val draftLabel = context.getString(R.string.draft)
        val fullText = "$draftLabel: $draftContent"
        val spannable = SpannableString(fullText)

        // Make "Draft:" red (length of draft label + colon)
        val redColor = Color.rgb(220, 20, 60) // Crimson red
        spannable.setSpan(
            ForegroundColorSpan(redColor),
            0,
            draftLabel.length + 1, // Length of localized "Draft" + ":"
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )

        return spannable
    }

    override fun getItemCount(): Int {
        return dataSet.size
    }

    @SuppressLint("NotifyDataSetChanged")
    fun setContacts(items: List<ChatListItem>) {
        dataSet = items
        notifyDataSetChanged()
    }

    fun setMessageDelivered(id: Long) {
        // Delivered status is no longer tracked in ChatListItem;
        // the list will be refreshed on next data load.
    }
}