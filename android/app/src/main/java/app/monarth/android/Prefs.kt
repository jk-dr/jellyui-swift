package app.monarth.android

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** What UserDefaults is on iPhone: small values kept between launches, under the same keys. */
object Prefs {
    val d: SharedPreferences by lazy { App.ctx.getSharedPreferences("monarth", Context.MODE_PRIVATE) }
    fun string(k: String): String? = d.getString(k, null)
    fun int(k: String, v: Int = 0) = d.getInt(k, v)
    fun long(k: String, v: Long = 0) = d.getLong(k, v)
    fun bool(k: String, v: Boolean = false) = d.getBoolean(k, v)
    fun double(k: String, v: Double = 0.0) = d.getString(k, null)?.toDoubleOrNull() ?: v
    /** a list in its order (kept as JSON: a string set has none) */
    fun strings(k: String): List<String> = d.getString(k, null)?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() } ?: emptyList()
    fun set(k: String, v: Any?) = d.edit {
        when (v) {
            null -> remove(k); is String -> putString(k, v); is Int -> putInt(k, v); is Long -> putLong(k, v)
            is Boolean -> putBoolean(k, v); is Double -> putString(k, v.toString())
            is List<*> -> putString(k, json.encodeToString(v.map { it.toString() }))
            else -> error("Prefs can't keep $v")
        }
    }
}

/** A setting kept on the phone that screens follow: `var skipBack by Pref("s.skipBack", 10)`. Types: String, Int, Long, Boolean, Double. */
class Pref<T : Any>(private val key: String, private val default: T) : ReadWriteProperty<Any?, T> {
    @Suppress("UNCHECKED_CAST")
    private val state = mutableStateOf(
        when (default) {
            is String -> Prefs.string(key) ?: default; is Int -> Prefs.int(key, default); is Long -> Prefs.long(key, default)
            is Boolean -> Prefs.bool(key, default); is Double -> Prefs.double(key, default); else -> error("Pref type")
        } as T,
    )
    override fun getValue(thisRef: Any?, property: KProperty<*>): T = state.value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) { state.value = value; Prefs.set(key, value) }
}
