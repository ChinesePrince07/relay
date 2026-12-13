# R8 rules for the release build. The libraries ship their own consumer rules too; these keep
# what this app reaches by reflection or generated code.

# kotlinx.serialization: keep the generated serializers of this app's @Serializable classes.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class org.andypandy.relay.** {
    *** Companion;
    *** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class org.andypandy.relay.**$$serializer { *; }

# WorkManager builds workers by class name through reflection.
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Google Play services auth (AuthorizationClient) parcelables.
-keep class com.google.android.gms.auth.api.identity.** { *; }
