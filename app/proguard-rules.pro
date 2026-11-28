# The native bridge registers RdpNative's methods by name and calls back into these interfaces.
-keep class io.github.mateusseiboth.ponte.rdp.RdpNative { *; }
-keep interface io.github.mateusseiboth.ponte.rdp.NativeCallbacks { *; }
-keep interface io.github.mateusseiboth.ponte.rdp.DriveCallbacks { *; }
-keep class * implements io.github.mateusseiboth.ponte.rdp.NativeCallbacks { *; }
-keep class * implements io.github.mateusseiboth.ponte.rdp.DriveCallbacks { *; }
