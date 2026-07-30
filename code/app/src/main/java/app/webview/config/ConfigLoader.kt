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
        if (v is Collection<*> && v.isNotEmpty()) {
            v.map { it.toString() }
        } else null
    } catch (e: Exception) {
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
        null
    }
}

fun getFromAppConfigInt(fieldName: String, default: Int? = null): Int? {
    return try {
        val v = fieldFromAppConfig(fieldName)
        when {
            v == null -> default
            v is Int -> v
            v is Number -> v.toInt()
            else -> default
        }
    } catch (e: Exception) {
        default
    }
}

fun getFromAppConfigBooleanNullable(fieldName: String): Boolean? {
    return try {
        val v = fieldFromAppConfig(fieldName)
        if (v == null) null else v as? Boolean
    } catch (e: Exception) {
        null
    }
}

private fun fieldFromAppConfig(fieldName: String): Any? {
    return try {
        val configClass = Class.forName("app.webview.config.AppConfig")
        val configObj = configClass.getField("INSTANCE").get(null)
        val field = configObj.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        field.get(configObj)
    } catch (e: Exception) {
        throw e
    }
}