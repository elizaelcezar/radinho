package app.radinho.ptt.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.radinho.ptt.data.Contact
import app.radinho.ptt.protocol.PeerInfo
import app.radinho.ptt.ui.components.BottomActionBar
import app.radinho.ptt.ui.components.PrimaryButton
import app.radinho.ptt.ui.components.SecondaryButton
import app.radinho.ptt.ui.components.radinhoBackground
import app.radinho.ptt.ui.theme.Cream
import app.radinho.ptt.ui.theme.CreamMuted
import app.radinho.ptt.ui.theme.Mint
import app.radinho.ptt.ui.theme.Orange
import app.radinho.ptt.ui.theme.OrangeSoft
import app.radinho.ptt.ui.theme.OutlineDark
import app.radinho.ptt.ui.theme.Surface1
import app.radinho.ptt.ui.theme.Surface2

/** Contatos vistos em canais: mostra quem está disponível e permite falar em privado direto. */
@Composable
fun ContactsScreen(
    state: UiState,
    onBack: () -> Unit,
    onCall: (Contact) -> Unit,
    onOpenChannel: (Contact) -> Unit,
) {
    fun onlinePeer(contact: Contact): Pair<ChannelUiState, PeerInfo>? =
        state.channels.firstNotNullOfOrNull { ch ->
            val peer = ch.session.peers.firstOrNull {
                it.id != ch.session.myId && it.name.equals(contact.name, ignoreCase = true)
            }
            if (peer != null) ch to peer else null
        }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .radinhoBackground()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.padding(horizontal = 18.dp)) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Contatos",
                    style = MaterialTheme.typography.titleLarge,
                    color = Cream,
                    fontWeight = FontWeight.Bold,
                    fontSize = 24.sp,
                )
                Text(
                    text = "Pessoas que já estiveram com você em um canal.",
                    style = MaterialTheme.typography.bodySmall,
                    color = CreamMuted,
                )
                Spacer(Modifier.height(10.dp))
            }
            if (state.contacts.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = "Nenhum contato ainda",
                        style = MaterialTheme.typography.titleMedium,
                        color = Cream,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Entre em um canal e as pessoas que aparecerem ficam salvas aqui, só no seu aparelho.",
                        style = MaterialTheme.typography.bodySmall,
                        color = CreamMuted,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.contacts, key = { it.name }) { contact ->
                        val online = onlinePeer(contact)
                        val shape = RoundedCornerShape(20.dp)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Brush.linearGradient(listOf(Surface2, Surface1)), shape)
                                .padding(12.dp),
                        ) {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .background(if (online != null) Mint.copy(alpha = 0.20f) else OrangeSoft, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = contact.name.trim().take(1).uppercase().ifEmpty { "?" },
                                            style = MaterialTheme.typography.titleMedium,
                                            color = if (online != null) Mint else Orange,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = contact.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = Cream,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val lastChannel = contact.channel?.let { "Canal $it" } ?: "Sem canal salvo"
                                        Text(
                                            text = if (online != null) {
                                                "Disponível agora · ${online.first.tabLabel}"
                                            } else {
                                                "Último contato: $lastChannel · ${contact.mode.title}"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (online != null) Mint else CreamMuted,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                if (online != null) {
                                    PrimaryButton(
                                        text = "Falar direto com ${contact.name}",
                                        onClick = { onCall(contact) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else if (contact.channel != null) {
                                    SecondaryButton(
                                        text = "Chamar no canal ${contact.channel}",
                                        onClick = { onOpenChannel(contact) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = "Para chamar, a pessoa precisa estar nesse canal.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = CreamMuted,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        BottomActionBar(modifier = Modifier.align(Alignment.BottomCenter)) {
            SecondaryButton(text = "Voltar", onClick = onBack)
        }
    }
}
