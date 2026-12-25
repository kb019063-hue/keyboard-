package tribixbite.cleverkeys

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources

/**
 * Mock classes for testing CleverKeys components
 * Kotlin implementation with test-friendly interfaces
 */

/**
 * Mock SharedPreferences for testing
 */
class MockSharedPreferences : SharedPreferences {

    private val data = mutableMapOf<String, Any?>()

    /**
     * How many of the next commits change the values but report that the write failed, as
     * SharedPreferences does when the disk is full. For testing the failure paths.
     */
    var failCommits = 0

    /** How many commits have been made so far, so [failCommitNumbers] can name one of them. */
    var commitsSoFar = 0

    /**
     * The 1-based numbers of the commits that change the values but report failure — for a
     * path that writes two keys in a row, where only the SECOND write must fail.
     */
    var failCommitNumbers: Set<Int> = emptySet()

    /**
     * When true a getter whose key holds a value of ANOTHER type throws `ClassCastException`,
     * as Android's own SharedPreferences does. Off by default: the getters here have always
     * answered the default instead, and older tests rely on that. [putRaw] puts such a value
     * in place.
     */
    var strictTypes = false
    private val listeners = mutableSetOf<SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun getAll(): Map<String, *> = data.toMap()

    @Suppress("UNCHECKED_CAST")
    private fun <T> typed(key: String, wanted: Class<*>, defValue: T?): T? {
        val stored = data[key] ?: return defValue
        if (!wanted.isInstance(stored)) {
            if (strictTypes) throw ClassCastException("$key holds a ${stored.javaClass.simpleName}, not a ${wanted.simpleName}")
            return defValue
        }
        return stored as T
    }

    override fun getString(key: String, defValue: String?): String? = typed(key, String::class.java, defValue)
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? =
        typed(key, Set::class.java, defValues)
    override fun getInt(key: String, defValue: Int): Int = typed(key, Int::class.javaObjectType, defValue) ?: defValue
    override fun getLong(key: String, defValue: Long): Long = typed(key, Long::class.javaObjectType, defValue) ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = typed(key, Float::class.javaObjectType, defValue) ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = typed(key, Boolean::class.javaObjectType, defValue) ?: defValue
    override fun contains(key: String): Boolean = data.containsKey(key)
    
    override fun edit(): SharedPreferences.Editor = MockEditor()
    
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners.add(listener)
    }
    
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners.remove(listener)
    }
    
    // Test helpers
    fun putInt(key: String, value: Int) = data.put(key, value)
    fun putFloat(key: String, value: Float) = data.put(key, value)
    fun putBoolean(key: String, value: Boolean) = data.put(key, value)
    fun putString(key: String, value: String) = data.put(key, value)

    /** Store [value] under [key] whatever its type, as another version of the app might have left it. */
    fun putRaw(key: String, value: Any?) {
        data[key] = value
    }
    
    private inner class MockEditor : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        
        override fun putString(key: String, value: String?): SharedPreferences.Editor {
            pending[key] = value
            return this
        }
        
        override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor {
            pending[key] = values
            return this
        }
        
        override fun putInt(key: String, value: Int): SharedPreferences.Editor {
            pending[key] = value
            return this
        }
        
        override fun putLong(key: String, value: Long): SharedPreferences.Editor {
            pending[key] = value
            return this
        }
        
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor {
            pending[key] = value
            return this
        }
        
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
            pending[key] = value
            return this
        }
        
        override fun remove(key: String): SharedPreferences.Editor {
            pending[key] = null
            return this
        }
        
        override fun clear(): SharedPreferences.Editor {
            pending.clear()
            data.clear()
            return this
        }
        
        override fun commit(): Boolean {
            val changed = pending.keys.toList()
            data.putAll(pending)
            pending.clear()
            notifyListeners(changed)
            commitsSoFar++
            if (failCommits > 0) {
                failCommits--
                return false
            }
            return commitsSoFar !in failCommitNumbers
        }
        
        override fun apply() {
            commit()
        }
        
        private fun notifyListeners(changed: List<String>) {
            listeners.forEach { listener ->
                changed.forEach { key ->
                    listener.onSharedPreferenceChanged(this@MockSharedPreferences, key)
                }
            }
        }
    }
}

/**
 * Mock Context for testing using ContextWrapper
 * This avoids having to implement all abstract Context methods
 */
class MockContext : android.content.ContextWrapper(null) {

    private val mockPrefs = MockSharedPreferences()

    override fun getPackageName() = "tribixbite.cleverkeys.test"
    override fun getApplicationContext(): Context = this

    // Stub implementations for required methods
    override fun getSystemService(name: String): Any? = null
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = mockPrefs

    override fun getClassLoader(): ClassLoader = javaClass.classLoader
    override fun getMainLooper(): android.os.Looper = android.os.Looper.getMainLooper()
    override fun getApplicationInfo(): android.content.pm.ApplicationInfo = android.content.pm.ApplicationInfo()
}