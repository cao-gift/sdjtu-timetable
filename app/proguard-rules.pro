# 已排队的 WorkManager 任务按原始类名恢复。
-keep class com.ecut.campus.** extends androidx.work.ListenableWorker { public <init>(...); }

# AGP 9 / R8 严格模式下，room-runtime:2.6.1 自带的 `-keep class * extends androidx.room.RoomDatabase`
# 未保留无参构造，导致 WorkManager 启动时反射实例化 WorkDatabase_Impl 直接闪退。
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class * implements androidx.versionedparcelable.VersionedParcelable {
    <init>();
}
