# Keep JNI methods
-keepclasseswithmembernames class * {
    native <methods>;
}

-keep class com.byedpi.smart.core.ByeDpiProxy { *; }

-keep,allowoptimization class com.byedpi.smart.core.TProxyService { *; }
-keep,allowoptimization class com.byedpi.smart.ui.** { *; }
-keep,allowoptimization class com.byedpi.smart.services.** { *; }
-keep,allowoptimization class com.byedpi.smart.receiver.** { *; }

-keep,allowoptimization class com.byedpi.smart.data.** {
    <fields>;
}

-keep class com.byedpi.smart.optimizer.** { <fields>; }
-keep class com.byedpi.smart.measure.** { <fields>; }
-keep class com.byedpi.smart.adaptive.** { <fields>; }

-keepattributes Signature
-keepattributes *Annotation*

-repackageclasses 'com.byedpi.smart'
-renamesourcefileattribute ''
-keepattributes SourceFile,InnerClasses,EnclosingMethod,Signature,RuntimeVisibleAnnotations,*Annotation*,*Parcelable*
-allowaccessmodification
-dontusemixedcaseclassnames
-adaptclassstrings
-adaptresourcefilecontents **.xml,**.json
-adaptresourcefilenames **.xml,**.json
