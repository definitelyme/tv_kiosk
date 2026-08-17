# The app has no reflective entry points and adds no @JavascriptInterface
# bridges, so R8's defaults are sufficient. If a JS bridge is ever added, its
# class and annotated methods must be kept here or R8 will rename them and the
# page's calls will silently no-op.

# Keep line numbers so release crash reports stay readable.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
