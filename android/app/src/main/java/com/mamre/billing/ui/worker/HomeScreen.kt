package com.mamre.billing.ui.worker

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mamre.billing.domain.export.ExportDue
import com.mamre.billing.domain.export.exportReminderText
import com.mamre.billing.ui.DataLabelChip
import com.mamre.billing.ui.SessionViewModel
import com.mamre.billing.domain.auth.Role
import androidx.compose.foundation.layout.Spacer
import com.mamre.billing.ui.components.AppCard
import com.mamre.billing.ui.components.AppTopBar
import com.mamre.billing.ui.components.SecondaryButton
import com.mamre.billing.ui.admin.AdminRoutes
import com.mamre.billing.domain.setup.SetupGaps
import com.mamre.billing.ui.theme.Spacing

/** One Home tile (Doc 2 s10, W1). */
enum class HomeTile(val title: String) {
    NEW_INVOICE("New invoice"),
    RECORD_PAYMENT("Record payment"),
    RETURN("Return"),
    TODAYS_INVOICES("Today's invoices"),
}

/** W1 Home: the Owner's name and device code on top, a large New invoice tile, a 2x2 grid with the switch to the Admin area. */
@Composable
fun HomeScreen(
    onTile: (HomeTile) -> Unit,
    onAdminArea: () -> Unit,
    onOpenExport: () -> Unit = {},
    onOpenSetup: (String) -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
    session: SessionViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val account by session.account.collectAsStateWithLifecycle()
    // B8 e: a salesman sees the Sales area only: no Admin tile, no Export card, no Finish setup card (its items open Admin screens).
    val isAdmin = account?.role == Role.ADMIN
    val onLockNow = session::logOut
    // A product added in Admin has no flow to the Home: ask again whenever the Home is back in front.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshSetup() }
    Column(Modifier.fillMaxSize()) {
        AppTopBar(
            // The business name is a Settings value, never a string in the code (Doc 1 A-31).
            title = state.businessName.ifBlank { "Billing" },
            showLogo = true,
            subtitle = "${account?.displayName.orEmpty().ifBlank { "Not logged in" }} - device ${state.deviceCode}",
            actions = {
                DataLabelChip()
                LogOutButton(onClick = onLockNow)
            },
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            NewInvoiceTile(onClick = { onTile(HomeTile.NEW_INVOICE) })
            Text(
                "Invoices today: ${state.invoicesToday}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(vertical = Spacing.xs),
            )
            if (isAdmin && state.setup.any) FinishSetupCard(state.setup, onOpenSetup)
            if (isAdmin) state.exportDue?.let { ExportReminderCard(it, onOpenExport) }
            // Each row is as tall as its taller tile, so all four tiles are the same size.
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                GridTile("Record payment", Icons.Default.Payments, Modifier.weight(1f).fillMaxHeight()) {
                    onTile(HomeTile.RECORD_PAYMENT)
                }
                GridTile("Return", Icons.Default.Replay, Modifier.weight(1f).fillMaxHeight()) {
                    onTile(HomeTile.RETURN)
                }
            }
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                GridTile("Today's invoices", Icons.Default.Today, Modifier.weight(1f).fillMaxHeight()) {
                    onTile(HomeTile.TODAYS_INVOICES)
                }
                if (isAdmin) {
                    GridTile("Admin area", Icons.Default.AdminPanelSettings, Modifier.weight(1f).fillMaxHeight()) { onAdminArea() }
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * The quiet export reminder (Doc 1 s11.1, A-26): no popup, nothing blocked. The app cannot see whether the automatic
 * backup works, so the Export stays the copy the Owner can check. "Open Export" is the one-tap switch to the Admin area, straight to the Export screen.
 */
@Composable
private fun ExportReminderCard(due: ExportDue, onOpenExport: () -> Unit) {
    AppCard(containerColor = MaterialTheme.colorScheme.surfaceVariant) {
        Text(exportReminderText(due), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SecondaryButton("Open Export", onClick = onOpenExport, modifier = Modifier.padding(top = Spacing.sm))
    }
}

/**
 * The top bar's Log out: locks the app at once and shows the login. Only the lock icon, named Log out for screen readers: a text label took the
 * title's width at font scale 1.3 and 360 dp and squeezed the business name into a column.
 */
@Composable
private fun LogOutButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.Default.Lock, contentDescription = "Log out")
    }
}

@Composable
private fun NewInvoiceTile(onClick: () -> Unit) {
    AppCard(
        onClick = onClick,
        containerColor = MaterialTheme.colorScheme.primary,
        minContentHeight = 120.dp,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Icon(
                Icons.Default.Receipt,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(36.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    "New invoice",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Text(
                    "Choose a customer and add packets",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.padding(top = Spacing.xs),
                )
            }
        }
    }
}

@Composable
private fun GridTile(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    detail: String? = null,
    onClick: () -> Unit,
) {
    AppCard(
        onClick = onClick,
        modifier = modifier,
        minContentHeight = 96.dp,
        contentPadding = Spacing.md,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.xs))
        // Every tile reserves the detail line so tiles with and without one match.
        Text(
            detail ?: " ",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The Finish setup card (Doc 1 s2.1 FR-3): shown while anything needed for billing is missing; each line opens the Admin screen that
 * fixes it. It blocks nothing and carries no money. A missing price is a count, never an amount.
 */
@Composable
private fun FinishSetupCard(gaps: SetupGaps, onOpen: (String) -> Unit) {
    AppCard(containerColor = MaterialTheme.colorScheme.surfaceVariant) {
        Text("Finish setup", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (gaps.businessDetails) {
            SecondaryButton("Business details", onClick = { onOpen(AdminRoutes.SETTINGS) }, modifier = Modifier.padding(top = Spacing.sm))
        }
        if (gaps.missingPrices > 0) {
            SecondaryButton("Prices: ${gaps.missingPrices} missing", onClick = { onOpen(AdminRoutes.PRICES) }, modifier = Modifier.padding(top = Spacing.sm))
        }
    }
}
