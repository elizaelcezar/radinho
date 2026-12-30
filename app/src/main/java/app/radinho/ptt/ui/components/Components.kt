package app.radinho.ptt.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.radinho.ptt.ui.Mode
import app.radinho.ptt.ui.theme.Bg
import app.radinho.ptt.ui.theme.Cream
import app.radinho.ptt.ui.theme.CreamMuted
import app.radinho.ptt.ui.theme.Orange
import app.radinho.ptt.ui.theme.OutlineDark
import app.radinho.ptt.ui.theme.Surface1
import app.radinho.ptt.ui.theme.Surface2


/** Fundo escuro com brilho radial laranja (identidade visual do Radinho). */
fun Modifier.radinhoBackground(): Modifier = drawBehind {
    drawRect(
        brush = Brush.verticalGradient(
            listOf(Color(0xFF172031), Bg, Color(0xFF05070B))
        )
    )
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Orange.copy(alpha = 0.13f), Color.Transparent),
            center = Offset(size.width * 0.5f, size.height * 0.20f),
            radius = size.width * 0.9f,
        )
    )
}

fun modeIcon(mode: Mode): ImageVector = when (mode) {
    Mode.AUTO -> Icons.Rounded.AutoAwesome
    Mode.BLUETOOTH -> Icons.Rounded.Bluetooth
    Mode.WIFI -> Icons.Rounded.Wifi
    Mode.INTERNET -> Icons.Rounded.Public
}

/** Símbolo de ondas de rádio ((•)) desenhado em Canvas. */
@Composable
fun RadioMark(
    modifier: Modifier = Modifier,
    color: Color = Orange,
    dotColor: Color = color,
) {
    Canvas(modifier = modifier.semantics { contentDescription = "Símbolo do Radinho" }) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val unit = size.minDimension
        val stroke = Stroke(width = unit * 0.085f, cap = StrokeCap.Round)
        val radii = listOf(0.17f, 0.30f, 0.43f)
        for (r in radii) {
            val radius = unit * r
            // arcos à direita e à esquerda, abertos ~80°
            val halfAngle = 40f
            val sweep = halfAngle * 2f
            drawArc(
                color = color,
                startAngle = -halfAngle,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(c.x - radius, c.y - radius),
                size = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f),
                style = stroke,
            )
            drawArc(
                color = color,
                startAngle = 180f - halfAngle,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(c.x - radius, c.y - radius),
                size = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f),
                style = stroke,
            )
        }
        drawCircle(color = dotColor, radius = unit * 0.075f, center = c)
    }
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .shadow(
                elevation = if (enabled) 14.dp else 0.dp,
                shape = RoundedCornerShape(18.dp),
                clip = false,
                ambientColor = Orange.copy(alpha = 0.45f),
                spotColor = Orange.copy(alpha = 0.45f),
            ),
        shape = RoundedCornerShape(20.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Orange,
            contentColor = Bg,
            disabledContainerColor = Surface2,
            disabledContentColor = CreamMuted,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, if (enabled) OutlineDark else OutlineDark.copy(alpha = 0.5f)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Surface1,
            contentColor = Cream,
            disabledContentColor = CreamMuted,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** Etiqueta arredondada (código do canal, informações do topo). */
@Composable
fun InfoPill(
    text: String,
    modifier: Modifier = Modifier,
    textColor: Color = Cream,
    background: Color = Surface2,
    maxLines: Int = 1,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = background,
    ) {
        Text(
            text = text,
            color = textColor,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
fun Dot(color: Color, size: Dp = 8.dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .background(color, CircleShape)
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = CreamMuted,
        letterSpacing = 1.sp,
        modifier = modifier,
    )
}

fun copyToClipboard(context: Context, text: String, label: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    manager?.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
fun IconActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Cream,
    background: Color = Color.Transparent,
    size: Dp = 48.dp,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(size)
            .background(background, CircleShape)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
    }
}

@Composable
fun PanelCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(Surface2, Surface1)))
            .border(1.dp, OutlineDark.copy(alpha = 0.85f), shape)
    ) {
        Box(Modifier.padding(16.dp)) { content() }
    }
}

/** Barra inferior fixa para ações/navegação ao alcance do polegar. */
@Composable
fun BottomActionBar(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Surface2, Surface1)))
            .border(1.dp, OutlineDark.copy(alpha = 0.9f), shape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
fun JoinRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
