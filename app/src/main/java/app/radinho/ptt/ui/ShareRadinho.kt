package app.radinho.ptt.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import app.radinho.ptt.R
import java.io.File

/** Ícone do Radinho gerado como PNG no cache para anexar no compartilhamento. */
private fun shareIconUri(context: Context): Uri? = runCatching {
    val dir = File(context.filesDir, "share").apply { mkdirs() }
    val file = File(dir, "radinho_share.png")
    if (!file.exists() || file.length() == 0L) {
        context.resources.openRawResource(R.raw.radinho_share).use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
    }
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}.getOrNull()

/**
 * Compartilha o Radinho no WhatsApp (ou WhatsApp Business; se não houver, abre o seletor)
 * com o ícone do app e o link estável da última versão.
 */
fun shareRadinhoToWhatsApp(context: Context) {
    val link = "https://github.com/elizaelcezar/radinho/releases/latest/download/Radinho-latest.apk"
    val message = "Baixe o Radinho e fale comigo ao vivo: $link"
    val icon = shareIconUri(context)
    val base = Intent(Intent.ACTION_SEND).apply {
        type = if (icon != null) "image/png" else "text/plain"
        putExtra(Intent.EXTRA_TEXT, message)
        if (icon != null) {
            putExtra(Intent.EXTRA_STREAM, icon)
            clipData = ClipData.newUri(context.contentResolver, "Radinho", icon)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    val targetPackages = listOf("com.whatsapp", "com.whatsapp.w4b")
    if (icon != null) {
        targetPackages.forEach { pkg ->
            runCatching { context.grantUriPermission(pkg, icon, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }
    for (pkg in targetPackages) {
        if (runCatching { context.startActivity(Intent(base).setPackage(pkg)) }.isSuccess) return
    }
    runCatching { context.startActivity(Intent.createChooser(base, "Compartilhar Radinho")) }
}
