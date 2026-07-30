// Shared reflection helper for unit tests that need to mutate
// `app.webview.config.AppConfig` at runtime to exercise the
// ConfigLoader reflection path (F-09, F-17, F-19, F-24).
//
// The production `AppConfig` is a generated Kotlin `object` whose
// fields are read via reflection. Tests want to flip a flag (e.g.
// `WEBVIEW_ENABLE_DOWNLOADS = true`) and observe how the production
// code reacts. The original inline helper in each test file
// (`field.set(instance, value)`) was broken in three ways:
//
//   1. `ClassNotFoundException` — the unit-test classpath had no
//      `app.webview.config.AppConfig`. (Fixed by the test-fixture in
//      the same package.)
//   2. `IllegalArgumentException` — the helper accepted a `String`
//      for any field, but Boolean and `List<String>` fields reject
//      a String value via `Field.set`. This helper coerces common
//      String encodings ("true", "false", "[]", "[\"a\", \"b\"]")
//      to the target field type before setting.
//   3. `IllegalAccessException` — Kotlin `const val` compiles to
//      `public static final` with a ConstantValue attribute that
//      `Field.set` cannot mutate. The test fixture therefore
//      declares its fields as `var @JvmField`, which are plain
//      mutable instance fields on the AppConfig singleton.
//
// `clearFlag` resets the field to its "absent" default (false for
// Boolean, empty list for List/Set, null for everything else) so
// that the next test sees the documented default state, matching
// the behaviour the production ConfigLoader exhibits when the
// field is missing.
package app.webview.config

import java.lang.reflect.ParameterizedType

internal object AppConfigReflection {

    /**
     * Set [name] on the AppConfig singleton, coercing [value] to the
     * field's declared type. Supported coercions:
     *   - Boolean  ← "true" / "false" (case-insensitive)
     *   - Int      ← "123"
     *   - String   ← passed through
     *   - List<T>  ← JSON-ish string: "[]" or "[\"a\", \"b\"]"
     *   - Set<T>   ← same syntax as List
     *
     * @throws NoSuchFieldException if the field does not exist
     * @throws IllegalArgumentException if the value cannot be coerced
     */
    fun setFlag(name: String, value: Any?) {
        val cls = Class.forName("app.webview.config.AppConfig")
        val instance = cls.getField("INSTANCE").get(null)
        val field = instance.javaClass.getDeclaredField(name)
        field.isAccessible = true
        val coerced = coerce(field.genericType, value)
        field.set(instance, coerced)
    }

    /**
     * Reset [name] on the AppConfig singleton to its documented
     * "absent" default (false / emptyList / null).
     */
    fun clearFlag(name: String) {
        val cls = Class.forName("app.webview.config.AppConfig")
        val instance = cls.getField("INSTANCE").get(null)
        val field = instance.javaClass.getDeclaredField(name)
        field.isAccessible = true
        field.set(instance, defaultFor(field.genericType))
    }

    private fun coerce(type: java.lang.reflect.Type, value: Any?): Any? {
        if (value == null) return defaultFor(type)
        return when {
            type == java.lang.Boolean.TYPE -> java.lang.Boolean.parseBoolean(value.toString())
            type == java.lang.Integer.TYPE -> java.lang.Integer.parseInt(value.toString())
            type is Class<*> && type == java.lang.Boolean::class.java -> java.lang.Boolean.parseBoolean(value.toString())
            type is Class<*> && type == java.lang.Integer::class.java -> java.lang.Integer.parseInt(value.toString())
            type is Class<*> && type == String::class.java -> value.toString()
            type is ParameterizedType -> {
                val raw = type.rawType as Class<*>
                val elements = parseStringCollection(value)
                when {
                    List::class.java.isAssignableFrom(raw) -> elements
                    Set::class.java.isAssignableFrom(raw) -> elements.toSet()
                    else -> value
                }
            }
            else -> value
        }
    }

    private fun defaultFor(type: java.lang.reflect.Type): Any? = when {
        type == java.lang.Boolean.TYPE -> false
        type == java.lang.Integer.TYPE -> 0
        type is Class<*> && type == java.lang.Boolean::class.java -> null
        type is Class<*> && type == java.lang.Integer::class.java -> null
        type is Class<*> && type == String::class.java -> ""
        type is ParameterizedType -> emptyList<String>()
        else -> null
    }

    private fun parseStringCollection(value: Any): List<String> {
        val raw = value.toString().trim()
        if (raw.isEmpty() || raw == "[]") return emptyList()
        val inner = raw.removePrefix("[").removeSuffix("]").trim()
        if (inner.isEmpty()) return emptyList()
        return inner.split(",").map { token ->
            token.trim().trim('"').trim('\'')
        }
    }
}
