package org.gtlcore.gtlcore.integration.ftbquests;

import org.gtlcore.gtlcore.GTLCore;

import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Properties;

/** FTB Quests reads and edits a real directory. Only upgrade known pack originals. */
public final class BundledQuests {

    private BundledQuests() {}

    public static void install() {
        if (!ModList.get().isLoaded("ftbquests")) return;
        Path bundle = ModList.get().getModFileById(GTLCore.MOD_ID).getFile().findResource("gtlcore", "c2");
        Path directory = FMLPaths.CONFIGDIR.get().resolve("ftbquests/quests");
        try {
            install(bundle, directory);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not install GTL quests in " + directory, e);
        }
    }

    static void install(Path bundle, Path directory) throws IOException {
        Properties previous = new Properties();
        try (var reader = Files.newBufferedReader(bundle.resolve("previous-quests.properties"))) {
            previous.load(reader);
        }
        Path source = bundle.resolve("quests");
        try (var files = Files.walk(source)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String name = source.relativize(file).toString().replace('\\', '/');
                Path target = directory.resolve(name);
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    String old = previous.getProperty(name);
                    if (old == null || !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) continue;
                    String current = normalized(target);
                    if (current.equals(normalized(file))) continue;
                    if (!old.equals(digest(current))) {
                        GTLCore.LOGGER.info("Keeping customized quest file {}", name);
                        continue;
                    }
                }
                Files.createDirectories(target.getParent());
                Path temp = Files.createTempFile(target.getParent(), "gtl-quest-", ".tmp");
                try {
                    Files.copy(file, temp, StandardCopyOption.REPLACE_EXISTING);
                    try {
                        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    } catch (AtomicMoveNotSupportedException ignored) {
                        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
        }
    }

    private static String normalized(Path file) throws IOException {
        return Files.readString(file).replace("\r\n", "\n");
    }

    private static String digest(String text) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
