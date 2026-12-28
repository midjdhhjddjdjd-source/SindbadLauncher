# This file is published to the app as a consumer proguard file, and a consumer file may not
# carry global options: AGP fails :Terracotta:exportReleaseConsumerProguardFiles with
# "Global keep option -renamesourcefileattribute was specified as a consumerProguardFile".
# The two lines that used to be here (-keepattributes SourceFile,LineNumberTable and
# -renamesourcefileattribute SourceFile) are set by the app's own proguard-rules.pro, which is
# where they belong: they govern the app's R8 run, not this library's.

-keep class net.burningtnt.terracotta.TerracottaAndroidAPI {
    native <methods>;
    private static int onVpnServiceStateChanged(...);
}

-keep class net.burningtnt.terracotta.TerracottaAndroidAPI$Metadata {
    *;
}
-keep interface net.burningtnt.terracotta.TerracottaAndroidAPI$VpnServiceCallback {
    *;
}
-keep interface net.burningtnt.terracotta.TerracottaAndroidAPI$VpnServiceRequest {
    *;
}
