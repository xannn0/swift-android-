package dev.swift.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.swift.android.Account
import dev.swift.android.Prefs

/**
 * Accounts. Offline accounts are real (stored locally, no secrets). Microsoft and third-party
 * sign-in are not built, so the dialog lists them as unavailable rather than offering a dead button.
 */
@Composable
fun AccountsScreen(prefs: Prefs) {
    var accounts by remember { mutableStateOf(prefs.accounts()) }
    var selected by remember { mutableStateOf(prefs.selectedAccount()?.id) }
    var adding by remember { mutableStateOf(false) }
    fun refresh() { accounts = prefs.accounts(); selected = prefs.selectedAccount()?.id }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val current = accounts.firstOrNull { it.id == selected }
        SwiftCard(Modifier.weight(0.8f).fillMaxHeight(), title = "SELECTED") {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(96.dp).background(SwiftColors.Accent.copy(alpha = 0.16f), RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
                    Text((current?.name?.take(1) ?: "?").uppercase(), fontSize = 44.sp, fontWeight = FontWeight.Black, color = SwiftColors.Accent)
                }
                Spacer(Modifier.height(12.dp))
                Text(current?.name ?: "No account", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = SwiftColors.TextPrimary)
                Text(
                    if (current == null) "Add an account to continue." else "Offline account. It can't join online-mode servers.",
                    color = SwiftColors.TextSecondary, fontSize = 12.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text("Skin preview isn't built yet.", color = SwiftColors.Disabled, fontSize = 11.sp)
            }
        }
        Column(Modifier.weight(1.4f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Chip("Add account", selected = true) { adding = true }
            if (accounts.isEmpty()) PendingCard("No accounts yet.")
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(accounts, key = { it.id }) { a -> AccountRow(a, a.id == selected, onSelect = { prefs.selectedAccountId = a.id; refresh() }, onDelete = { prefs.removeAccount(a.id); refresh() }) }
            }
        }
    }
    if (adding) AddAccountDialog(prefs, onDone = { adding = false; refresh() })
}

@Composable
private fun AccountRow(a: Account, selected: Boolean, onSelect: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(if (selected) SwiftColors.Accent.copy(alpha = 0.16f) else SwiftColors.Card, RoundedCornerShape(16.dp))
            .clickableNoRipple(onSelect).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(a.name, color = SwiftColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text("Offline · ${a.id}", color = SwiftColors.TextSecondary, fontSize = 11.sp, maxLines = 1)
        }
        Chip("Remove", false, onDelete)
    }
}

@Composable
private fun AddAccountDialog(prefs: Prefs, onDone: () -> Unit) {
    var offline by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDone,
        containerColor = SwiftColors.Surface,
        title = { Text("Add account", color = SwiftColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!offline) {
                    Text("Microsoft: not available yet", color = SwiftColors.Disabled, fontSize = 14.sp)
                    Text("Third-party (authlib): not available yet", color = SwiftColors.Disabled, fontSize = 14.sp)
                    Chip("Offline account", selected = true) { offline = true }
                } else {
                    Text("Username", color = SwiftColors.TextSecondary, fontSize = 12.sp)
                    Box(Modifier.fillMaxWidth().background(SwiftColors.Card, RoundedCornerShape(12.dp)).padding(12.dp)) {
                        BasicTextField(
                            value = name, onValueChange = { name = it; error = null }, singleLine = true,
                            textStyle = TextStyle(color = SwiftColors.TextPrimary, fontSize = 15.sp),
                            cursorBrush = SolidColor(SwiftColors.Accent), modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    error?.let { Text(it, color = SwiftColors.Error, fontSize = 12.sp) }
                }
            }
        },
        confirmButton = {
            if (offline) TextButton({ val e = prefs.addOfflineAccount(name.trim()); if (e == null) onDone() else error = e }) { Text("Add", color = SwiftColors.Accent) }
        },
        dismissButton = { TextButton(onDone) { Text("Cancel", color = SwiftColors.TextSecondary) } },
    )
}
