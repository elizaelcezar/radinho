package app.radinho.ptt.data

import android.content.Context
import android.os.Build
import android.provider.Settings
import app.radinho.ptt.BuildConfig
import app.radinho.ptt.protocol.ServerUrl
import app.radinho.ptt.protocol.Validation

/** Preferências locais (SharedPreferences): nome, servidor de internet e modo de toque do PTT. */
class Prefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val appContext = context.applicationContext

    val defaultName: String by lazy { detectDeviceName() }

    var name: String
        get() = prefs.getString(KEY_NAME, null) ?: defaultName
        set(value) = prefs.edit().putString(KEY_NAME, value).apply()

    var serverUrl: String?
        get() = prefs.getString(KEY_SERVER, null)?.let { ServerUrl.normalize(it, BuildConfig.DEBUG) }
        set(value) {
            if (value.isNullOrBlank()) prefs.edit().remove(KEY_SERVER).apply()
            else prefs.edit().putString(KEY_SERVER, value).apply()
        }

    var tapToTalk: Boolean
        get() = prefs.getBoolean(KEY_TAP, false)
        set(value) = prefs.edit().putBoolean(KEY_TAP, value).apply()

    /** Salas criadas pelo usuário (código + modo de criação; mais recentes por último, sem duplicatas). */
    var savedRooms: List<SavedRoom>
        get() = RoomBook.parse(prefs.getString(KEY_ROOMS, null))
        set(value) {
            prefs.edit().putString(KEY_ROOMS, RoomBook.encode(value)).apply()
        }

    /** Id local aleatório persistente de 8 hexadecimais para o modo Automático. */
    val node: String
        get() {
            app.radinho.ptt.service.AutoPolicy.parseNode(prefs.getString(KEY_NODE, null))?.let { return it }
            val generated = app.radinho.ptt.service.AutoPolicy.generateNode()
            prefs.edit().putString(KEY_NODE, generated).apply()
            return generated
        }

    private fun detectDeviceName(): String {
        val raw = runCatching {
            Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME)
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: Build.MODEL?.takeIf { it.isNotBlank() }
            ?: "Meu celular"
        return Validation.sanitizeName(raw, MAX_UI_NAME, "Meu celular")
    }

    companion object {
        private const val FILE = "radinho_prefs"
        private const val KEY_NAME = "name"
        private const val KEY_SERVER = "server_url"
        private const val KEY_TAP = "tap_to_talk"
        private const val KEY_NODE = "auto_node"
        private const val KEY_ROOMS = "saved_rooms"
        const val MAX_UI_NAME = 20
        const val MAX_SAVED_ROOMS = RoomBook.MAX
    }
}
