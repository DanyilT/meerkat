package com.danyt.meerkat.core.links

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.FieldButton
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.net.formatIpInput
import com.danyt.meerkat.core.net.isOnLinkOnly

/**
 * A field for the address of a DNS server, which takes nothing else. IPv4 is typed on a number pad, with the dots
 * coming by themselves. The button at the end changes over to IPv6, for which the keyboard needs letters. An address of
 * either kind can be pasted.
 *
 * @param isWrong whether it holds no address that a server can have.
 * @param trailing something more at its end, such as a button that saves the server.
 */
@Composable
fun DnsServerField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    isWrong: Boolean,
    imeAction: ImeAction,
    modifier: Modifier = Modifier,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    trailing: (@Composable () -> Unit)? = null,
) {
    var wantsV6 by rememberSaveable { mutableStateOf(false) }
    // What is in the field says it, and what was there last when there are only digits.
    val isV6 = ':' in value || wantsV6 && '.' !in value
    LaunchedEffect(value) { if (':' in value) wantsV6 = true else if ('.' in value) wantsV6 = false }
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = label,
        placeholder = stringResource(
            if (isV6) R.string.dns_server_example_v6 else R.string.tool_dns_custom_placeholder,
        ),
        error = if (isWrong) stringResource(dnsServerError(value)) else null,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (isV6) KeyboardType.Ascii else KeyboardType.Phone,
            autoCorrectEnabled = false,
            imeAction = imeAction,
        ),
        keyboardActions = keyboardActions,
        transformInput = { old, new -> formatIpInput(old, new, isV6) },
        clearable = true,
        trailing = {
            trailing?.invoke()
            val other = stringResource(if (isV6) R.string.ipv4 else R.string.ipv6)
            FieldButton(
                contentDescription = stringResource(R.string.dns_server_type, other),
                onClick = {
                    // What is there is of no use to the other kind.
                    if (value.isNotEmpty()) onValueChange("")
                    wantsV6 = !isV6
                },
            ) {
                Text(
                    text = other,
                    style = AppTheme.typography.subhead,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.colors.accent,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }
        },
    )
}

/** Why there cannot be a DNS server at [address]. */
@StringRes
fun dnsServerError(address: String): Int =
    if (isOnLinkOnly(address)) R.string.dns_server_link_local else R.string.tool_dns_bad_server

@Preview
@Composable
private fun DnsServerFieldPreview() {
    AppTheme {
        Column(
            modifier = Modifier.background(AppTheme.colors.background).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            listOf("", "192.168.1.5", "2620:fe::fe").forEach { start ->
                var text by remember { mutableStateOf(start) }
                DnsServerField(text, { text = it }, "Address", isWrong = false, ImeAction.Done)
            }
        }
    }
}
