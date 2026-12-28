
# EvalEx reads the rules of its operators and functions from annotations while the app runs.
-keepattributes RuntimeVisibleAnnotations
-keep,allowobfuscation class * extends com.ezylang.evalex.operators.AbstractOperator { <init>(); }
-keep,allowobfuscation class * extends com.ezylang.evalex.functions.AbstractFunction { <init>(); }
# A mark left by the tool it was written with. Nothing uses it.
-dontwarn lombok.Generated

# Unused code is still removed, but names and line numbers stay, so a log points to the right line.
-dontobfuscate
-dontoptimize
-keepattributes SourceFile,LineNumberTable
