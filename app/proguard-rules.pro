# kotlinx.serialization – klasy @Serializable
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers @kotlinx.serialization.Serializable class pl.ktotaniej.** {
    *** Companion;
    *** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class pl.ktotaniej.**$$serializer { *; }
-keepclassmembers class pl.ktotaniej.** {
    *** Companion;
}
-dontwarn org.slf4j.**
