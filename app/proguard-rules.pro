# Hearth. Libraries (OkHttp, kotlinx.serialization, ML Kit, Compose) ship their own rules.
# The recognised-recipe JSON model is read with kotlinx.serialization.
-keep class app.hearth.recognition.RecognizedRecipe { *; }
-keep class app.hearth.recognition.RecognizedIngredient { *; }
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Shrunk, but names kept, so the crash details the app shows can be read.
-dontobfuscate

# ML Kit (the QR scanner and on-phone recipe reading) sets itself up by creating
# its registrars by name, from the manifest. Without their constructors it starts
# half-empty and the scanner fails with a NullPointerException.
-keep class * implements com.google.firebase.components.ComponentRegistrar { public <init>(); }

# The home-screen widget's actions (tick an item off) are created by name by Glance.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }
