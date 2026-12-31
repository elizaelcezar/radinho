package app.radinho.ptt.ui

import android.content.Context
import android.content.Intent

/** Página pública com Open Graph (ícone pequeno + texto + link) para o preview do WhatsApp. */
const val RADINHO_SHARE_PAGE_URL = "https://radinho.168.138.247.146.sslip.io/baixar"

/**
 * Compartilha o Radinho no WhatsApp (ou WhatsApp Business; se não houver, abre o seletor)
 * apenas com texto + link público. O WhatsApp busca o ícone pequeno e o título no Open Graph.
 */
fun shareRadinhoToWhatsApp(context: Context) {
    val message = "Baixe o Radinho e fale comigo ao vivo: $RADINHO_SHARE_PAGE_URL"
    val base = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, message)
    }
    for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
        if (runCatching { context.startActivity(Intent(base).setPackage(pkg)) }.isSuccess) return
    }
    runCatching { context.startActivity(Intent.createChooser(base, "Compartilhar Radinho")) }
}
