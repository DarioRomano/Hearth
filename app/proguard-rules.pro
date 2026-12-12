# Hearth. Libraries (OkHttp, kotlinx.serialization, ML Kit, Compose) ship their own rules.
# The recognised-recipe JSON model is read with kotlinx.serialization.
-keep class app.hearth.recognition.RecognizedRecipe { *; }
-keep class app.hearth.recognition.RecognizedIngredient { *; }
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Shrunk, but names kept, so the crash details the app shows can be read.
-dontobfuscate
