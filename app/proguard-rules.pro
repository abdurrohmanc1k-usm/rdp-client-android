# The native bridge registers RdpNative's methods by name and calls back into these interfaces.
-keep class br.com.capivapp.rdpclient.rdp.RdpNative { *; }
-keep interface br.com.capivapp.rdpclient.rdp.NativeCallbacks { *; }
-keep interface br.com.capivapp.rdpclient.rdp.DriveCallbacks { *; }
-keep class * implements br.com.capivapp.rdpclient.rdp.NativeCallbacks { *; }
-keep class * implements br.com.capivapp.rdpclient.rdp.DriveCallbacks { *; }
