package com.ecut.campus.data;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * 课表归档损坏隔离与原子替换回滚工具（纯 Java，无 Android 依赖，便于 JVM 单测）。
 */
public final class ArchiveQuarantine {

    public static final int MAX_QUARANTINE_FILES = 6;

    /** 可注入文件操作接口，便于单元测试模拟 renameTo / delete 失败。 */
    public interface FileOps {
        boolean rename(File src, File dst);
        boolean delete(File file);
    }

    public static final FileOps DEFAULT_OPS = new FileOps() {
        @Override public boolean rename(File src, File dst) { return src.renameTo(dst); }
        @Override public boolean delete(File file) { return !file.exists() || file.delete(); }
    };

    private ArchiveQuarantine() {}

    /**
     * 将损坏的原始内容另存到隔离目录，避免下次保存时静默丢失。
     * 按内容哈希去重（同内容不重复落盘），超出上限自动清理最旧文件。
     * 返回实际落盘（或已存在同哈希）的文件，失败返回 null。
     */
    public static File quarantineRaw(File quarantineDir, String tag, String rawContent, long nowMs) {
        if (quarantineDir == null || rawContent == null || rawContent.isEmpty()) return null;
        try {
            if (!quarantineDir.exists() && !quarantineDir.mkdirs()) return null;
            String safeTag = (tag == null || tag.trim().isEmpty())
                    ? "unknown" : tag.trim().replaceAll("[^a-zA-Z0-9_-]", "_");
            String hash = shortHash(rawContent);
            String hashSuffix = "_" + hash + ".json";
            File[] existing = quarantineDir.listFiles();
            if (existing != null) {
                for (File f : existing) {
                    if (f.isFile() && f.getName().endsWith(hashSuffix)) {
                        return f;
                    }
                }
            }
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date(nowMs));
            File out = new File(quarantineDir, "corrupt_" + safeTag + "_" + stamp + hashSuffix);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(rawContent.getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
            pruneOld(quarantineDir, MAX_QUARANTINE_FILES);
            return out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static void pruneOld(File quarantineDir, int maxKeep) {
        if (quarantineDir == null || !quarantineDir.isDirectory() || maxKeep <= 0) return;
        File[] files = quarantineDir.listFiles(File::isFile);
        if (files == null || files.length <= maxKeep) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed()
                .thenComparing(File::getName, Comparator.reverseOrder()));
        for (int i = maxKeep; i < files.length; i++) {
            //noinspection ResultOfMethodCallIgnored
            files[i].delete();
        }
    }

    /**
     * 安全原子替换目标文件（带 .bak 回滚与替换后校验）：
     * 1. 先写入 .tmp 并 fsync；
     * 2. 若目标文件存在，先改名为 .bak（改名失败则直接中止，原文件完好）；
     * 3. 将 .tmp 改名为目标文件；
     * 4. 若改名失败或 verifier 校验未通过，则删掉残缺目标并把 .bak 恢复回原位；
     * 5. 全部成功后才清理 .bak。
     */
    public static boolean replaceFileSafely(File target, byte[] newBytes,
                                            Predicate<File> verifier, FileOps ops) {
        if (target == null || newBytes == null) return false;
        FileOps fileOps = ops == null ? DEFAULT_OPS : ops;
        File dir = target.getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs()) return false;

        File tmp = new File(dir, target.getName() + "." + System.nanoTime() + ".tmp");
        File bak = new File(dir, target.getName() + ".bak");

        try {
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(newBytes);
                fos.flush();
                fos.getFD().sync();
            }
        } catch (Throwable e) {
            fileOps.delete(tmp);
            return false;
        }

        // 仅有备份可读时，必须先恢复并重新读取，不能用基于空数据的修改覆盖最后的有效副本。
        if (bak.isFile() && (!target.isFile() || (verifier != null && !safeTest(verifier, target)))) {
            fileOps.delete(tmp);
            return false;
        }
        boolean hadOriginal = target.exists();
        if (hadOriginal) {
            if (bak.exists()) fileOps.delete(bak);
            if (!fileOps.rename(target, bak)) {
                fileOps.delete(tmp);
                return false;
            }
        }

        boolean renamed = fileOps.rename(tmp, target);
        boolean verified = renamed && (verifier == null || safeTest(verifier, target));
        if (!verified) {
            if (target.exists()) fileOps.delete(target);
            if (hadOriginal && bak.exists()) {
                fileOps.rename(bak, target);
            }
            if (tmp.exists()) fileOps.delete(tmp);
            return false;
        }

        if (hadOriginal && bak.exists()) {
            fileOps.delete(bak);
        }
        return true;
    }

    /**
     * 启动/读取前自愈：若上次原子替换在将原文件改名为 .bak 后进程中断退出（主文件缺失或已损坏，但 .bak 合法），
     * 自动从 .bak 恢复主文件；返回 true 表示执行了恢复。
     */
    public static boolean recoverInterruptedReplace(File target, Predicate<File> verifier, FileOps ops) {
        if (target == null) return false;
        FileOps fileOps = ops == null ? DEFAULT_OPS : ops;
        File dir = target.getParentFile();
        if (dir == null) return false;
        File bak = new File(dir, target.getName() + ".bak");
        if (!bak.isFile()) return false;

        try {
            if (target.isFile() && (verifier == null || verifier.test(target))) return false;
            if (verifier != null && !verifier.test(bak)) return false;
        } catch (RuntimeException | OutOfMemoryError unavailable) {
            // 无法执行校验不等于文件损坏。保留两份原件，待下次读取。
            return false;
        }

        // 检验失败也可能来自暂时的读取错误，切勿在确认可替换前删除主文件。
        if (target.exists() && fileOps == DEFAULT_OPS) {
            try {
                java.nio.file.Files.move(bak.toPath(), target.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return true;
            } catch (IOException | UnsupportedOperationException e) {
                return false;
            }
        }
        return fileOps.rename(bak, target);
    }

    /** 清空隔离目录中保存的所有损坏原始副本（用于用户主动执行「清空本地数据」）。 */
    public static void clearQuarantineDir(File quarantineDir) {
        if (quarantineDir == null || !quarantineDir.isDirectory()) return;
        File[] files = quarantineDir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f != null && f.isFile()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    public static byte[] readAllBytes(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static boolean safeTest(Predicate<File> verifier, File target) {
        try {
            return verifier.test(target);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static String shortHash(String s) {
        long h = 0xcbf29ce484222325L;
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
            h ^= (b & 0xffL);
            h *= 0x100000001b3L;
        }
        String hex = Long.toHexString(h);
        return hex.length() >= 8 ? hex.substring(0, 8) : hex;
    }
}
