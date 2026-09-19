package com.revertron.mimir.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.RecyclerView
import com.revertron.mimir.R
import org.bouncycastle.util.encoders.Hex

/**
 * One row of the mediators screen. Covers both registered mediators and
 * pending invitations to one, since they look the same and differ only in what
 * tapping them does — [isInvitation] tells the activity which.
 *
 * Display strings are built by the activity, which owns the resources; the
 * adapter only paints them.
 */
data class MediatorRow(
    val pubkey: ByteArray,
    val title: String,
    val subtitle: String,
    val connected: Boolean,
    val isInvitation: Boolean,
) {
    // ByteArray fields break data-class equality; compare by content instead.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MediatorRow) return false
        return pubkey.contentEquals(other.pubkey) && title == other.title &&
                subtitle == other.subtitle && connected == other.connected &&
                isInvitation == other.isInvitation
    }

    override fun hashCode(): Int = pubkey.contentHashCode() * 31 + title.hashCode()
}

class MediatorAdapter(
    private val data: MutableList<MediatorRow>,
    private val onItemClick: (Int, View) -> Unit
) : RecyclerView.Adapter<MediatorAdapter.MediatorVH>() {

    inner class MediatorVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val dot: ImageView = itemView.findViewById(R.id.statusDot)
        val name: TextView = itemView.findViewById(R.id.mediatorName)
        val pubkey: TextView = itemView.findViewById(R.id.mediatorPubkey)
        val subtitle: TextView = itemView.findViewById(R.id.mediatorSubtitle)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MediatorVH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_mediator, parent, false)
        return MediatorVH(view)
    }

    override fun onBindViewHolder(holder: MediatorVH, position: Int) {
        val context = holder.itemView.context
        val row = data[position]

        holder.name.text = row.title
        holder.pubkey.text = Hex.toHexString(row.pubkey).uppercase()
        holder.subtitle.text = row.subtitle

        // Tint the view, not the drawable: the shape is a shared resource, so
        // mutating it here would repaint every other row too.
        val color = if (row.connected) R.color.status_online else android.R.color.darker_gray
        ImageViewCompat.setImageTintList(
            holder.dot, ColorStateList.valueOf(ContextCompat.getColor(context, color))
        )

        holder.itemView.setOnClickListener { onItemClick(holder.bindingAdapterPosition, it) }
    }

    override fun getItemCount(): Int = data.size
}
