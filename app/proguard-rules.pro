# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.

# Preserve annotations, generics signatures, and reflection metadata
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Preserve Firestore data classes, no-arg constructors, and @PropertyName fields
-keepclassmembers class com.example.data.** {
    <init>(...);
    <fields>;
    <methods>;
}
-keep class com.example.data.** { *; }

# Preserve Gson-serialized E2EE, Backup, and App Lock Vault models
-keepclassmembers class com.example.crypto.** {
    <init>(...);
    <fields>;
}
-keep class com.example.crypto.** { *; }

-keepclassmembers class com.example.backup.** {
    <init>(...);
    <fields>;
}
-keep class com.example.backup.** { *; }

-keepclassmembers class com.example.security.** {
    <init>(...);
    <fields>;
}
-keep class com.example.security.** { *; }

# Preserve Tink cryptographic primitives & Gson TypeToken generics
-keep class com.google.crypto.tink.** { *; }
-keep class com.google.gson.** { *; }
-keep class * extends com.google.gson.reflect.TypeToken

# Preserve enum values() / valueOf() used in serialization and state mapping
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Preserve line numbers and source file names for crash stack traces
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
