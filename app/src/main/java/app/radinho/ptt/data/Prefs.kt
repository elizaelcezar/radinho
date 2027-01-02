package app.radinho.ptt.data

import android.content.Context
import android.provider.Settings
import app.radinho.ptt.BuildConfig
import app.radinho.ptt.protocol.ServerUrl
import app.radinho.ptt.protocol.UpdateRelease
import app.radinho.ptt.protocol.Validation
import java.security.MessageDigest

/** Preferências locais (SharedPreferences): nome, servidor de internet e modo de toque do PTT. */
class Prefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val appContext = context.applicationContext

    /** Nome escolhido pelo usuário; vazio até o primeiro acesso (sem nome genérico). */
    var name: String
        get() = prefs.getString(KEY_NAME, null)?.trim().orEmpty()
        set(value) {
            val trimmed = value.trim()
            if (trimmed.isEmpty()) prefs.edit().remove(KEY_NAME).apply()
            else prefs.edit().putString(KEY_NAME, trimmed).apply()
        }

    var serverUrl: String?
        get() = prefs.getString(KEY_SERVER, null)?.let { ServerUrl.normalize(it, BuildConfig.DEBUG) }
        set(value) {
            if (value.isNullOrBlank()) prefs.edit().remove(KEY_SERVER).apply()
            else prefs.edit().putString(KEY_SERVER, value).apply()
        }

    var tapToTalk: Boolean
        get() = prefs.getBoolean(KEY_TAP, false)
        set(value) = prefs.edit().putBoolean(KEY_TAP, value).apply()

    /** Sons curtas de interface (PTT, entrada/saída, sala criada, privado etc.). */
    var uiSounds: Boolean
        get() = prefs.getBoolean(KEY_SOUNDS, true)
        set(value) = prefs.edit().putBoolean(KEY_SOUNDS, value).apply()

    /** Dica de uso do PTT já vista: depois da primeira fala não repete instruções. */
    var pttHintSeen: Boolean
        get() = prefs.getBoolean(KEY_PTT_HINT, false)
        set(value) = prefs.edit().putBoolean(KEY_PTT_HINT, value).apply()

    /** Salas criadas pelo usuário (código + modo de criação; mais recentes por último, sem duplicatas). */
    var savedRooms: List<SavedRoom>
        get() = RoomBook.parse(prefs.getString(KEY_ROOMS, null))
        set(value) {
            prefs.edit().putString(KEY_ROOMS, RoomBook.encode(value)).apply()
        }

    /** Canais ativos (código + modo) para restaurar após fechar o app ou atualizar o APK. */
    var activeChannels: List<SavedRoom>
        get() = RoomBook.parse(prefs.getString(KEY_ACTIVE_CHANNELS, null))
        set(value) {
            prefs.edit().putString(KEY_ACTIVE_CHANNELS, RoomBook.encode(value)).apply()
        }

    /** Chave secreta local que mantém o criador como proprietário do canal ao sair/voltar. */
    fun ownerKey(room: String): String? =
        if (!Validation.isValidRoom(room)) null
        else prefs.getString("$KEY_OWNER_PREFIX$room", null)?.takeIf { it.length in 8..64 }

    fun setOwnerKey(room: String, key: String?) {
        if (!Validation.isValidRoom(room)) return
        if (key.isNullOrBlank()) prefs.edit().remove("$KEY_OWNER_PREFIX$room").apply()
        else prefs.edit().putString("$KEY_OWNER_PREFIX$room", key).apply()
    }

    /** Chave de proprietário persistente e determinística por aparelho + canal. */
    fun ensureOwnerKey(room: String): String {
        if (!Validation.isValidRoom(room)) return ""
        ownerKey(room)?.let { return it }
        val androidId = runCatching {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().ifBlank { "radinho-device" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$androidId|$room".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val key = "c" + digest.take(31)
        setOwnerKey(room, key)
        return key
    }

    /** Contatos vistos em canais (nome + último canal/modo), guardados só no aparelho. */
    var contacts: List<Contact>
        get() = ContactBook.parse(prefs.getString(KEY_CONTACTS, null))
        set(value) {
            prefs.edit().putString(KEY_CONTACTS, ContactBook.encode(value)).apply()
        }

    /** Id local aleatório persistente de 8 hexadecimais para o modo Automático. */
    val node: String
        get() {
            app.radinho.ptt.service.AutoPolicy.parseNode(prefs.getString(KEY_NODE, null))?.let { return it }
            val generated = app.radinho.ptt.service.AutoPolicy.generateNode()
            prefs.edit().putString(KEY_NODE, generated).apply()
            return generated
        }

    /** Última atualização conhecida: mantém o aviso na Home mesmo se a checagem falhar. */
    var cachedUpdate: UpdateRelease?
        get() {
            val version = prefs.getString(KEY_UPDATE_VERSION, null)?.takeIf { it.isNotBlank() } ?: return null
            val apkUrl = prefs.getString(KEY_UPDATE_URL, null)?.takeIf { it.startsWith("https://") } ?: return null
            val notes = prefs.getString(KEY_UPDATE_NOTES, null)
            return UpdateRelease(version, apkUrl, notes)
        }
        set(value) {
            if (value == null) {
                prefs.edit()
                    .remove(KEY_UPDATE_VERSION)
                    .remove(KEY_UPDATE_URL)
                    .remove(KEY_UPDATE_NOTES)
                    .apply()
            } else {
                prefs.edit()
                    .putString(KEY_UPDATE_VERSION, value.version)
                    .putString(KEY_UPDATE_URL, value.apkUrl)
                    .putString(KEY_UPDATE_NOTES, value.notes)
                    .apply()
            }
        }

    companion object {
        private const val FILE = "radinho_prefs"
        private const val KEY_UPDATE_VERSION = "update_version"
        private const val KEY_UPDATE_URL = "update_apk_url"
        private const val KEY_UPDATE_NOTES = "update_notes"
        private const val KEY_NAME = "name"
        private const val KEY_SERVER = "server_url"
        private const val KEY_TAP = "tap_to_talk"
        private const val KEY_SOUNDS = "ui_sounds"
        private const val KEY_PTT_HINT = "ptt_hint_seen"
        private const val KEY_NODE = "auto_node"
        private const val KEY_ROOMS = "saved_rooms"
        private const val KEY_CONTACTS = "contacts"
        private const val KEY_OWNER_PREFIX = "owner_key_"
        private const val KEY_ACTIVE_CHANNELS = "active_channels"
        const val MAX_UI_NAME = 20
        const val MAX_SAVED_ROOMS = RoomBook.MAX
    }
}
