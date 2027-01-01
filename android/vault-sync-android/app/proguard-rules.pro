# VaultSync Release R8 / ProGuard Rules

# Preserve app models, crypto engines, network configs & ReleaseConfigResolver
-keep class ir.jklqw.vaultsync.core.model.** { *; }
-keep class ir.jklqw.vaultsync.core.crypto.** { *; }
-keep class ir.jklqw.vaultsync.core.network.AllowedServerConfig { *; }
-keep class ir.jklqw.vaultsync.core.network.ReleaseConfigResolver { *; }
-keep class ir.jklqw.vaultsync.BuildConfig { *; }

# Preserve Android application, components, services, receivers & WorkManager workers
-keep public class ir.jklqw.vaultsync.VaultSyncApp { *; }
-keep public class ir.jklqw.vaultsync.MainActivity { *; }
-keep public class ir.jklqw.vaultsync.core.sync.SyncWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
    *;
}
-keep public class ir.jklqw.vaultsync.firewall.VaultFirewallVpnService { *; }
-keep public class ir.jklqw.vaultsync.modules.sms.SmsDeliverReceiver { *; }
-keep public class ir.jklqw.vaultsync.modules.sms.MmsWapPushReceiver { *; }
-keep public class ir.jklqw.vaultsync.modules.sms.HeadlessSmsSendService { *; }
-keep public class ir.jklqw.vaultsync.modules.calls.VaultInCallService { *; }
-keep public class ir.jklqw.vaultsync.modules.calls.VaultCallScreeningService { *; }
-keep public class ir.jklqw.vaultsync.core.launcher.VaultNotificationListenerService { *; }

# Preserve BouncyCastle lightweight PQC (ML-KEM-1024, ML-DSA-87, X25519, Ed25519, Argon2id, SHA3)
-keep class org.bouncycastle.pqc.crypto.** { *; }
-keep class org.bouncycastle.crypto.** { *; }
-keep class org.bouncycastle.math.** { *; }
-keep class org.bouncycastle.util.** { *; }
-keep class org.bouncycastle.asn1.** { *; }

# Suppress optional JVM/JCA references inside BouncyCastle not present on Android
-dontwarn java.lang.invoke.StringConcatFactory
-dontwarn javax.naming.**
-dontwarn org.bouncycastle.jce.provider.**
-dontwarn org.bouncycastle.jsse.**
-dontwarn org.bouncycastle.jcajce.provider.asymmetric.**
-dontwarn org.bouncycastle.pqc.jcajce.**
