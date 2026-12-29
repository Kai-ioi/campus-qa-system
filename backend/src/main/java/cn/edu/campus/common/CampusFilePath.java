package cn.edu.campus.common;

import org.h2.store.fs.FilePathWrapper;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** File-backed H2 on Windows: a metadata query can be inconclusive.
 * Ask the OS to open the existing file without creating or modifying it. */
public final class CampusFilePath extends FilePathWrapper {
    @Override public String getScheme() { return "campus"; }

    @Override public boolean canWrite() {
        if (super.canWrite()) return true;
        if (!getBase().isRegularFile() || !"file".equals(getBase().getScheme())) return false;
        try (var file = FileChannel.open(Path.of(getBase().toString()),
                StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            return file.isOpen();
        } catch (IOException | SecurityException e) {
            return false;
        }
    }
}
