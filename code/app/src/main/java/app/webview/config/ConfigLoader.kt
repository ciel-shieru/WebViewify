package app.webview.config

fun getFromAppConfigBoolean(fieldName: String, default: Boolean = false): Boolean {
    return try {
        val v = fieldFromAppConfig(fieldName)
        when {
            v is Boolean -> v
            v is Number -> v.toInt() != 0
            else -> default
        }
    } catch (e: Exception) {
        default
    }
}

fun getFromAppConfigString(fieldName: String, default: String = ""): String {
    return try {
        fieldFromAppConfig(fieldName)?.toString() ?: default
    } catch (e: Exception) {
        default
    }
}

fun getFromAppConfigStringNullable(fieldName: String): String? {
    return try {
        val v = fieldFromAppConfig(fieldName)
        if (v == null) null else v.toString()
    } catch (e: Exception) {
        null
    }
}

fun getFromAppConfigList(fieldName: String): List<String>? {
    return try {
        val v = fieldFromAppConfig(fieldName)
        android.util.Log.d("ConfigLoader", "Field $fieldName -> type=${v?.javaClass?.simpleName}, value=$v")
        if (v is Collection<*> && v.isNotEmpty()) {
            v.map { it.toString() }
        } else null
    } catch (e: Exception) {
        android.util.Log.e("ConfigLoader", "ERROR reading field $fieldName: ${e.javaClass.simpleName}: ${e.message}")
        android.util.Log.e("ConfigLoader", "STACKTRACE", e)
        null
    }
}

fun getFromAppConfigSet(fieldName: String): Set<String>? {
    return try {
        val v = fieldFromAppConfig(fieldName)
        if (v is Collection<*> && v.isNotEmpty()) {
            v.map { it.toString() }.toSet()
        } else null
    } catch (e: Exception) {
        android.util.Log.e("ConfigLoader", "ERROR reading field $fieldName: ${e.javaClass.simpleName}: ${e.message}")
        android.util.Log.e("ConfigLoader", "STACKTRACE", e)
        null
    }
}

private fun fieldFromAppConfig(fieldName: String): Any? {
    try {
        val configClass = Class.forName("app.webview.config.AppConfig")
        val configObj = configClass.getField("INSTANCE").get(null)
        val field = configObj.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.get(configObj)
    } catch (e: Exception) {
        android.util.Log.e("ConfigLoader", "fieldFromAppConfig($fieldName) failed: ${e.javaClass.simpleName}: ${e.message}", e)
        throw e
    }
}