# SQLCipher
-keep class net.zetetic.database.** { *; }

# kotlinx.serialization (modelos de backup y rutas de navegación)
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class app.controlfinanciero.** {
    *** Companion;
}
-keepclasseswithmembers class app.controlfinanciero.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ML Kit (lectura de constancias) y MapLibre cargan clases por nombre.
-keep class com.google.mlkit.** { *; }
-keep class org.maplibre.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn org.maplibre.**
