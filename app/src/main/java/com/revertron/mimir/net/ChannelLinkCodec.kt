package com.revertron.mimir.net

/**
 * Encode / decode public-channel invite links.
 *
 * Wire shape: `mimir://c/<mediator-pubkey-hex>/<chat-id>#<shared-key-base64url>`
 *
 * - `<mediator-pubkey-hex>`: 64 lowercase hex chars, the mediator's Ed25519 pubkey.
 * - `<chat-id>`: the mediator-assigned chat id, in decimal.
 * - `<shared-key-base64url>`: the channel's 32-byte shared key, base64url
 *   no-padding (43 chars). It lives in the fragment so link-logging
 *   middleware does not see it — but a public channel hands that key to
 *   everyone who follows the link, the mediator included. Confidentiality is
 *   not the point; the author signature on each post is what makes a
 *   channel's content trustworthy.
 *
 * Private channels do not use this: they are joined through an invite, like
 * a group, and their key never leaves the pairwise encrypted exchange.
 */
object ChannelLinkCodec {

    const val SHARED_KEY_LEN = 32
    const val PUBKEY_HEX_LEN = 64

    data class ChannelInvite(
        val mediatorPubkey: ByteArray,
        val chatId: Long,
        val sharedKey: ByteArray,
    )

    fun encode(mediatorPubkey: ByteArray, chatId: Long, sharedKey: ByteArray): String {
        require(mediatorPubkey.size == 32) { "mediator pubkey must be 32 bytes" }
        require(sharedKey.size == SHARED_KEY_LEN) { "shared key must be $SHARED_KEY_LEN bytes" }
        return "mimir://c/${mediatorPubkey.toHex()}/$chatId#${base64UrlEncode(sharedKey)}"
    }

    /**
     * Parse a `mimir://c/...` link. Returns null if it isn't a channel invite,
     * or if any part of it is malformed — a link without the key fragment is
     * useless, so it is rejected rather than half-accepted.
     */
    fun parse(uri: android.net.Uri): ChannelInvite? {
        if (uri.scheme != "mimir") return null
        // Android parses `mimir://c/<pk>/<id>` as authority="c", path="/<pk>/<id>".
        if (uri.host != "c") return null
        return fromParts(uri.path?.trim('/')?.split("/").orEmpty(), uri.fragment)
    }

    /**
     * Same link carried over the web mirror, where the authority is the site
     * and `parts` is the path after it: `["c", "<pk>", "<id>"]`.
     */
    fun fromWebParts(parts: List<String>, fragment: String?): ChannelInvite? {
        if (parts.firstOrNull() != "c") return null
        return fromParts(parts.drop(1), fragment)
    }

    /** `parts` is `["<pubkey-hex>", "<chat-id>"]`. */
    private fun fromParts(parts: List<String>, fragment: String?): ChannelInvite? {
        if (parts.size < 2) return null
        if (parts[0].length != PUBKEY_HEX_LEN) return null
        val mediatorPubkey = parts[0].hexToBytesOrNull() ?: return null
        val chatId = parts[1].toLongOrNull() ?: return null
        val sharedKey = fragment?.takeIf { it.isNotEmpty() }
            ?.let { base64UrlDecode(it) }
            ?.takeIf { it.size == SHARED_KEY_LEN }
            ?: return null
        return ChannelInvite(mediatorPubkey, chatId, sharedKey)
    }

    // ── Hex ───────────────────────────────────────────────────────────────

    private const val HEX_CHARS = "0123456789abcdef"

    private fun ByteArray.toHex(): String {
        val sb = StringBuilder(size * 2)
        for (b in this) {
            sb.append(HEX_CHARS[(b.toInt() ushr 4) and 0xF])
            sb.append(HEX_CHARS[b.toInt() and 0xF])
        }
        return sb.toString()
    }

    private fun String.hexToBytesOrNull(): ByteArray? {
        if (length % 2 != 0) return null
        val out = ByteArray(length / 2)
        for (i in out.indices) {
            val hi = hexDigit(this[i * 2]) ?: return null
            val lo = hexDigit(this[i * 2 + 1]) ?: return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private fun hexDigit(c: Char): Int? = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> null
    }

    // ── Base64url (no padding) ────────────────────────────────────────────

    private fun base64UrlEncode(bytes: ByteArray): String =
        android.util.Base64.encodeToString(
            bytes,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP,
        )

    private fun base64UrlDecode(s: String): ByteArray? = try {
        android.util.Base64.decode(
            s,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP,
        )
    } catch (_: IllegalArgumentException) {
        null
    }
}
