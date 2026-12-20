import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Rewrites the ONNX Runtime jar without debug symbols and without the native libraries of other
 * platforms. Run by build-runtime.js as: java StripNatives.java onnxruntime.jar win-x64
 */
public class StripNatives {

    private static final String NATIVES = "ai/onnxruntime/native/";

    public static void main(String[] args) throws IOException {
        Path jar = Path.of(args[0]);
        String platform = NATIVES + args[1] + "/";
        Path stripped = jar.resolveSibling(jar.getFileName() + ".tmp");
        int kept = 0;

        try (ZipFile source = new ZipFile(jar.toFile());
             ZipOutputStream target = new ZipOutputStream(Files.newOutputStream(stripped))) {
            for (ZipEntry entry : Collections.list(source.entries())) {
                String name = entry.getName();
                boolean isNative = name.startsWith(NATIVES) && !entry.isDirectory();
                if (isNative && (!name.startsWith(platform) || name.endsWith(".pdb") || name.contains(".dSYM/"))) {
                    continue;
                }
                if (isNative) {
                    kept++;
                }
                target.putNextEntry(new ZipEntry(name));
                try (InputStream in = source.getInputStream(entry)) {
                    in.transferTo((OutputStream) target);
                }
                target.closeEntry();
            }
        }

        if (kept == 0) {
            Files.delete(stripped);
            throw new IllegalStateException("No native library for " + args[1] + " in " + jar);
        }
        Files.move(stripped, jar, StandardCopyOption.REPLACE_EXISTING);
    }
}
