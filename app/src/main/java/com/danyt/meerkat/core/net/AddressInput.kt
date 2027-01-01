package com.danyt.meerkat.core.net

/**
 * Tidies an address field while the user types.
 *
 * - Only digits and dots are kept, plus `/` and `-` with [allowRange] (for "192.168.1.0/24" and
 *   "192.168.1.10-50").
 * - While typing at the end, a dot is added as soon as a number is complete: after three digits, or after two
 *   when no third digit could follow (26 and up). After the fourth number a `/` is added with [allowRange].
 * - A digit that would push a number past 255 starts the next number instead: "25" then "6" gives "25.6".
 * - A dot typed after the fourth number becomes a `/` with [allowRange], because number pads have a dot key
 *   but often hide the slash.
 * - Typing a dot or slash right after one that was added automatically does nothing, so both habits work.
 *
 * - A keystroke that could never lead to a valid address is refused: a fifth number, a number above 255, a
 *   prefix length above 32, a second slash.
 *
 * Nothing is added while deleting or editing in the middle, or once a `-` is present, because the end of a
 * range may be a short number such as "50". Digits can always be deleted, also all of a number between two dots: the
 * next ones are another number there.
 *
 * Of a pasted text with more in it, such as a link or an address with a port, only the address is taken.
 *
 * @param old the text before the change.
 * @param new the text the keyboard asks for.
 * @return the text to show.
 */
fun formatAddressInput(old: String, new: String, allowRange: Boolean): String {
    val allowed = if (allowRange) "0123456789./-" else "0123456789."
    val pasted = !isOneKey(old, new) && new.any { it !in allowed }
    val address = if (pasted) addressIn(new, allowRange) else null
    val text = (address ?: new).filter { it in allowed }
    val change = TextChange(old, new)
    if (change.added.isEmpty() && change.removed.all(Char::isDigit)) return text
    val result = autoSeparate(old, text, allowRange)
    // Refuse what cannot become an address. If the field somehow already held such text, let the edit through
    // so the user is never stuck.
    return if (isPartialAddress(result, allowRange) || !isPartialAddress(old, allowRange)) result else old
}

/**
 * The same for a field that takes an address of either kind, and no range. What is typed is an IPv4 address, or an IPv6
 * one where the user has said so with [isV6]: both can begin with the same digits, and there would be no telling where
 * a dot belongs. What is pasted can be either, whatever was said.
 */
fun formatIpInput(old: String, new: String, isV6: Boolean): String {
    val added = TextChange(old, new).added
    val isPasted = added.length > 1
    if (isPasted) ipv6In(new)?.let { return it }
    if (!isV6 && ':' !in old) return formatAddressInput(old, new, allowRange = false)
    if (isPasted) {
        addressIn(new, allowRange = false)?.let { return it }
        // No part of an address, although some of its letters could be.
        if (added.any { !isPartOfIpv6(it) && !it.isWhitespace() }) return old
    }
    val text = new.lowercase().filter(::isPartOfIpv6)
    // The first dot says that it is an IPv4 address after all.
    if (':' !in text && '.' in text && isPartialDotted(text)) return text
    // A word between colons can be deleted, too. What is left is no address until there is another one.
    return if (added.isEmpty() || isPartialIpv6(text) || !isPartialIpv6(old)) text else old
}

private fun isPartOfIpv6(char: Char) = isHexDigit(char) || char == ':' || char == '.'

/** What makes [new] of [old]: a piece that was [removed], and one that was [added] in its place. */
private class TextChange(old: String, new: String) {
    private val before = old.commonPrefixWith(new).length
    private val behind = old.drop(before).commonSuffixWith(new.drop(before)).length
    val removed = old.substring(before, old.length - behind)
    val added = new.substring(before, new.length - behind)
}

/** The first complete IPv6 address in [text], without the brackets, the port, or the zone that can be around it. */
private fun ipv6In(text: String): String? =
    Ipv6Candidate.findAll(text).map { it.value.lowercase() }.firstOrNull { parseIpv6(it) != null }

/** Whether [new] is [old] with one character put in somewhere. */
private fun isOneKey(old: String, new: String): Boolean =
    new.length == old.length + 1 && old.commonPrefixWith(new).length + old.commonSuffixWith(new).length >= old.length

/** The first complete address in [text], with the range behind it where that is [allowed][allowRange]. */
private fun addressIn(text: String, allowRange: Boolean): String? {
    // Behind the address of a link comes a page, such as "/24".
    val pattern = if (allowRange && "://" !in text) AddressOrRange else Address
    return pattern.find(text)?.value
}

private val Ipv6Candidate = Regex("[0-9a-fA-F.]*:[0-9a-fA-F:.]*[0-9a-fA-F:]")
private const val ADDRESS = """(?<![\d.])\d{1,3}(?:\.\d{1,3}){3}(?!\.?\d)"""
private val Address = Regex(ADDRESS)
private val AddressOrRange = Regex("""$ADDRESS(?:\s*/\s*\d{1,2}(?!\d)|\s*-\s*(?:$ADDRESS|\d{1,3}(?![\d.])))?""")

private fun autoSeparate(old: String, text: String, allowRange: Boolean): String {
    val typedAtEnd = text.length == old.length + 1 && text.startsWith(old)
    if (!typedAtEnd) return text

    val typed = text.last()
    // A separator typed by hand right after the same one: keep the one that is there.
    if ((typed == '.' || typed == '/') && old.endsWith(typed)) return old
    if ('-' in text || '/' in old) return text
    // A fifth number cannot follow, so a dot here can only mean "now the prefix length".
    if (typed == '.' && allowRange && old.count { it == '.' } == 3 && !old.endsWith('.')) return "$old/"
    if (!typed.isDigit()) return text

    val numbers = text.split('.')
    val last = numbers.last()
    val isFourth = numbers.size == 4
    return when {
        numbers.size > 4 || last.length > 3 -> text
        last.length == 3 && last.toInt() > 255 && !isFourth -> text.dropLast(1) + "." + typed
        last.length == 3 || (last.length == 2 && last.toInt() > 25) -> when {
            !isFourth -> "$text."
            allowRange -> "$text/"
            else -> text
        }
        else -> text
    }
}

/**
 * True when [text] is a valid address or target, or could still become one by typing more.
 *
 * With [allowRange] the forms are those of [parseTarget]: an address, `address/prefix`, `address-address`, or
 * `address-number`. Without it, only a single address.
 */
internal fun isPartialAddress(text: String, allowRange: Boolean): Boolean {
    if (text.isEmpty()) return true
    if (!allowRange) return isPartialDotted(text)
    return when {
        '-' in text -> {
            val start = text.substringBefore('-')
            val end = text.substringAfter('-')
            '/' !in text && Ipv4.parse(start) != null && '-' !in end && isPartialDotted(end)
        }
        '/' in text -> {
            val prefix = text.substringAfter('/')
            Ipv4.parse(text.substringBefore('/')) != null &&
                prefix.length <= 2 && prefix.all { it.isDigit() } && (prefix.isEmpty() || prefix.toInt() <= 32)
        }
        else -> isPartialDotted(text)
    }
}

/**
 * True when [text] is an IPv6 address, or could still become one by typing more: eight words of up to four hex digits,
 * with colons between them. Two colons stand for any number of zeros, once, and an IPv4 address for the last two words.
 */
internal fun isPartialIpv6(text: String): Boolean {
    if (text == ":") return true
    val hasGap = "::" in text
    if (":::" in text || hasGap && text.indexOf("::") != text.lastIndexOf("::")) return false
    if (text.startsWith(':') && !hasGap) return false
    val words = text.split(':')
    val last = words.last()
    // The dots of an IPv4 address only come behind everything else there has to be.
    if ('.' in last && !hasGap && words.size != IPV6_WORDS - 1) return false
    val count = words.count { it.isNotEmpty() } + if ('.' in last) 1 else 0
    val isFull = count == if (hasGap) IPV6_WORDS - 1 else IPV6_WORDS
    if (count > IPV6_WORDS || hasGap && count == IPV6_WORDS) return false
    // A single colon at the end asks for one more word.
    if (isFull && text.endsWith(':') && !text.endsWith("::")) return false
    return words.withIndex().all { (index, word) ->
        if ('.' in word) index == words.lastIndex && isPartialDotted(word) else {
            word.length <= IPV6_WORD_DIGITS && word.all(::isHexDigit)
        }
    }
}

/** Up to four numbers of at most three digits and at most 255, with single dots between them. */
private fun isPartialDotted(text: String): Boolean {
    if (text.isEmpty()) return true
    val numbers = text.split('.')
    if (numbers.size > 4) return false
    return numbers.withIndex().all { (index, number) ->
        val isLast = index == numbers.lastIndex
        when {
            number.isEmpty() -> isLast && index > 0
            else -> number.length <= 3 && number.all { it.isDigit() } && number.toInt() <= 255
        }
    }
}
