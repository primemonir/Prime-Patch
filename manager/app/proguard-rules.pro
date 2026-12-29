-dontwarn org.conscrypt.**
-dontwarn kotlinx.serialization.**

# Please add these rules to your existing keep rules in order to suppress warnings.
# This is generated automatically by the Android Gradle plugin.
-dontwarn com.google.auto.service.AutoService
-dontwarn com.google.j2objc.annotations.RetainedWith
-dontwarn javax.lang.model.SourceVersion
-dontwarn javax.lang.model.element.AnnotationMirror
-dontwarn javax.lang.model.element.AnnotationValue
-dontwarn javax.lang.model.element.Element
-dontwarn javax.lang.model.element.ElementKind
-dontwarn javax.lang.model.element.ElementVisitor
-dontwarn javax.lang.model.element.ExecutableElement
-dontwarn javax.lang.model.element.Modifier
-dontwarn javax.lang.model.element.Name
-dontwarn javax.lang.model.element.PackageElement
-dontwarn javax.lang.model.element.TypeElement
-dontwarn javax.lang.model.element.TypeParameterElement
-dontwarn javax.lang.model.element.VariableElement
-dontwarn javax.lang.model.type.ArrayType
-dontwarn javax.lang.model.type.DeclaredType
-dontwarn javax.lang.model.type.ExecutableType
-dontwarn javax.lang.model.type.TypeKind
-dontwarn javax.lang.model.type.TypeMirror
-dontwarn javax.lang.model.type.TypeVariable
-dontwarn javax.lang.model.type.TypeVisitor
-dontwarn javax.lang.model.util.AbstractAnnotationValueVisitor8
-dontwarn javax.lang.model.util.AbstractTypeVisitor8
-dontwarn javax.lang.model.util.ElementFilter
-dontwarn javax.lang.model.util.Elements
-dontwarn javax.lang.model.util.SimpleElementVisitor8
-dontwarn javax.lang.model.util.SimpleTypeVisitor7
-dontwarn javax.lang.model.util.SimpleTypeVisitor8
-dontwarn javax.lang.model.util.Types
-dontwarn javax.tools.Diagnostic$Kind
# --- Explicit keeps (do not rely on default rules / @Keep alone) ---

# JNI: cpp/jni.cc accesses Natives and Profile fields by name.
-keep class com.rifsxd.ksunext.Natives { *; }
-keep class com.rifsxd.ksunext.Natives$Profile { *; }
-keep class com.rifsxd.ksunext.Natives$Profile$RootProfileFlag { *; }
-keep class com.rifsxd.ksunext.Natives$Profile$Namespace { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Enum names are serialized to JSON (templates) and parsed back with valueOf.
-keep class com.rifsxd.ksunext.profile.Groups { *; }
-keep class com.rifsxd.ksunext.profile.Capabilities { *; }
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# @Parcelize navigation arguments: class names and CREATOR must survive.
-keep class com.rifsxd.ksunext.ui.viewmodel.SuperUserViewModel$AppInfo { *; }
-keep class com.rifsxd.ksunext.ui.viewmodel.TemplateViewModel$TemplateInfo { *; }
-keep class com.rifsxd.ksunext.ui.screen.FlashIt { *; }
-keep class com.rifsxd.ksunext.ui.screen.FlashIt$* { *; }
-keep class com.rifsxd.ksunext.ui.util.LkmSelection { *; }
-keep class com.rifsxd.ksunext.ui.util.LkmSelection$* { *; }
-keep class com.rifsxd.ksunext.ui.component.ConfirmDialogVisualsImpl { *; }
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# WebUI JS bridge: method names are the JavaScript API surface.
-keep class com.rifsxd.ksunext.ui.webui.WebViewInterface { *; }
-keep class com.rifsxd.ksunext.ui.webui.FileOutputStreamInterface { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# AIDL root service interface and its Stub/Proxy.
-keep class com.rifsxd.ksunext.IKsuInterface { *; }
-keep class com.rifsxd.ksunext.IKsuInterface$* { *; }
-keep class com.rifsxd.ksunext.KsuService { *; }
