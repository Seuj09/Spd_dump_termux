# R8 shrinking rules for Spdhost Android App v1.0.0.
# Preserve stack trace readability without disabling code/resource shrinking.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Entry points declared in AndroidManifest.xml (belt-and-suspenders with AAPT rules).
-keep public class io.github.seuj09.spdhost.SpdhostApp
-keep public class io.github.seuj09.spdhost.MainActivity
-keep public class io.github.seuj09.spdhost.engine.EngineService

# Enum values() / valueOf() used by Compose rememberSaveable state restoration.
-keepclassmembers enum io.github.seuj09.spdhost.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
