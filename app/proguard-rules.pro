# AQLAM release rules
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# WorkManager worker is created by reflection
-keep class com.aqlam.reader.BookTransferWorker { *; }
-keep class * extends androidx.work.ListenableWorker { <init>(...); }

# Tesseract (JNI)
-keep class com.googlecode.tesseract.android.** { *; }

# Apache POI (.doc via HWPF) - uses reflection and optional classes
-keep class org.apache.poi.hwpf.** { *; }
-keep class org.apache.poi.poifs.** { *; }
-keep class org.apache.poi.hpsf.** { *; }
-keep class org.apache.poi.util.** { *; }
-keep class org.apache.poi.common.** { *; }
-keep class org.apache.logging.log4j.** { *; }
-dontwarn org.apache.poi.**
-dontwarn org.apache.commons.**
-dontwarn org.apache.logging.**
-dontwarn org.apache.xmlbeans.**
-dontwarn org.osgi.**
-dontwarn aQute.**
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn javax.imageio.**
-dontwarn javax.xml.stream.**
-dontwarn javax.script.**
-dontwarn com.graphbuilder.**

# junrar
-dontwarn org.slf4j.**
-dontwarn com.github.junrar.**
-keep class com.github.junrar.** { *; }

# Room resolves its generated implementation from the database class at runtime.
-keepnames class com.aqlam.reader.LibraryIndex
-keep class com.aqlam.reader.LibraryIndex_Impl { public <init>(); }

# Preserve only the constructors/names of ML Kit component registrars discovered at runtime.
-keep class com.google.mlkit.** implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
}
