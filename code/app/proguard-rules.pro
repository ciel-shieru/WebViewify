# WebViewify ProGuard rules
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*
-keep public class * extends android.app.Application
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider

# Runtime policy is read reflectively by name, including private backing fields.
-keep class app.webview.config.AppConfig { *; }
