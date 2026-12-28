import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

// Run from the repository root with Java 17+. Never print, overwrite or commit private keys.
class GeneratePushKeys {
    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !args[0].matches("mailto:[A-Za-z0-9._+-]+@[A-Za-z0-9.-]+")) {
            throw new IllegalArgumentException("Usage: java ops/GeneratePushKeys.java mailto:admin@example.org");
        }
        URI contact = URI.create(args[0]);
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        var pair = generator.generateKeyPair();
        var encoder = Base64.getEncoder();
        String config = "APHRODITE_PUSH_SUBJECT=" + contact + "\n"
                + "APHRODITE_PUSH_PUBLIC_KEY=" + encoder.encodeToString(pair.getPublic().getEncoded()) + "\n"
                + "APHRODITE_PUSH_PRIVATE_KEY=" + encoder.encodeToString(pair.getPrivate().getEncoded()) + "\n";
        Path path = Path.of(".env.local");
        if (path.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            var ownerOnly = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
            try (var writer = Files.newByteChannel(path, java.util.Set.of(StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE), ownerOnly)) {
                var bytes = java.nio.charset.StandardCharsets.UTF_8.encode(config);
                while (bytes.hasRemaining()) writer.write(bytes);
            }
        } else {
            Files.writeString(path, config, StandardOpenOption.CREATE_NEW);
        }
        System.out.println("Created .env.local. Keep it private and reuse the pair on all replicas.");
    }
}
