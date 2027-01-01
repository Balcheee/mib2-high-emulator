package emu;

import java.io.IOException;
import java.io.InputStream;

/** A folder tree inside an image file of the update. */
interface Tree extends AutoCloseable {
    char FILE = 'f', LINK = 'l', FOLDER = 'd';

    interface Visitor {
        /** path: without a slash at the beginning; data: the content of a file, or where a link leads to */
        void entry(String path, char kind, long size, InputStream data) throws IOException;
    }

    /** Names a folder before what is inside it. */
    void each(Visitor v) throws IOException;

    @Override void close() throws IOException;
}
