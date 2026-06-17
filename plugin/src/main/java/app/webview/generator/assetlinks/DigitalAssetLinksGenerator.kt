package app.webview.generator.assetlinks

class DigitalAssetLinksGenerator {

    fun generate(
        appId: String,
        certFingerprint: String,
        hosts: List<String>,
        includeAppLinks: Boolean = false
    ): String {
        val relations = mutableListOf<String>()
        relations.add("\"delegate_permission/common.get_login_creds\"")

        if (includeAppLinks) {
            relations.add("\"delegate_permission/common.handle_all_urls\"")
        }

        val relationsJson = relations.joinToString(",\n      ")

        return """
            [
              {
                "relation": [
          ${relationsJson}
                ],
                "target": {
                  "namespace": "android_app",
                  "package_name": "$appId",
                  "sha256_cert_fingerprints": [
                    "$certFingerprint"
                  ]
                }
              }
            ]
        """.trimIndent()
    }

    fun generateWithFingerprints(
        appId: String,
        certFingerprints: List<String>,
        hosts: List<String>,
        includeAppLinks: Boolean = false
    ): String {
        val relations = mutableListOf<String>()
        relations.add("\"delegate_permission/common.get_login_creds\"")

        if (includeAppLinks) {
            relations.add("\"delegate_permission/common.handle_all_urls\"")
        }

        val relationsJson = relations.joinToString(",\n      ")

        val fingerprintsJson = certFingerprints.joinToString(",\n                    ") { "\"$it\"" }

        return """
            [
              {
                "relation": [
          ${relationsJson}
                ],
                "target": {
                  "namespace": "android_app",
                  "package_name": "$appId",
                  "sha256_cert_fingerprints": [
                    $fingerprintsJson
                  ]
                }
              }
            ]
        """.trimIndent()
    }
}
