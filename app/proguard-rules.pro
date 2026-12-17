# The server settings are read and written reflectively through Gson.
-keepclassmembers class org.crabplay.api.ServerSettings {
    @com.google.gson.annotations.SerializedName <fields>;
}

# The server's JNI verifier uses the client application class loader.
-keep class org.rustls.platformverifier.** { *; }
