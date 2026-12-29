# Venom Ban Checker main app — R8 full-mode keep rules.
# Only manifest components keep names; everything else is
# renamed, repackaged and minified. No reflection is used.
-keep class com.venombanchecker.app.MainActivity { *; }
-keep class com.venombanchecker.app.WatchReceiver { *; }
-keep class com.venombanchecker.app.BootReceiver { *; }
-keep class com.venombanchecker.app.CheckWidget { *; }
-keep class com.venombanchecker.app.UpdateProvider { *; }
-keep class com.venombanchecker.app.ShareProvider { *; }
-keep class com.venombanchecker.app.R { *; }
-keep class com.venombanchecker.app.R$* { *; }
-repackageclasses
-allowaccessmodification
-overloadaggressively
-mergeinterfacesaggressively
-dontpreverify
-dontusemixedcaseclassnames
-keepattributes Exceptions
-renamesourcefileattribute SourceFile
-adaptresourcefilenames
-adaptresourcefilecontents
-dontwarn **
# Telegram Login WebView bridge: JS calls these by name.
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
