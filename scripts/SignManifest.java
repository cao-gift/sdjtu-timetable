import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** 用与 APK 相同的签名配置为标准输入的 UTF-8 清单签名。只输出 Base64 签名。 */
class SignManifest {
    public static void main(String[] args) throws Exception {
        Path config = Path.of("keystore.properties");
        if (!Files.isRegularFile(config))
            config = Path.of(System.getProperty("user.home"), ".config", "lvlv", "signing", "keystore.properties");
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(config)) { props.load(in); }
        KeyStore ks = KeyStore.getInstance(Path.of(props.getProperty("storeFile")).toFile(),
                props.getProperty("storePassword").toCharArray());
        PrivateKey key = (PrivateKey) ks.getKey(props.getProperty("keyAlias"),
                props.getProperty("keyPassword").toCharArray());
        Signature sig = Signature.getInstance("EC".equalsIgnoreCase(key.getAlgorithm())
                ? "SHA256withECDSA" : "SHA256withRSA");
        sig.initSign(key);
        sig.update(System.in.readAllBytes());
        System.out.print(Base64.getEncoder().encodeToString(sig.sign()));
    }
}
