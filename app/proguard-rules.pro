# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.playhm.android.**$$serializer { *; }
-keepclassmembers class com.playhm.android.** {
    *** Companion;
}
-keepclasseswithmembers class com.playhm.android.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp & Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**

# Jsoup HTML parser
-keeppackagenames org.jsoup.nodes

# Room
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**
