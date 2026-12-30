package com.terry.sketchpad.storage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.ExifInterface;

import com.terry.sketchpad.engine.Document;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LibraryTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private File root;
    private Library library;

    @Before public void open() {
        root = new File(folder.getRoot(), "books");
        library = new Library(root);
    }

    private void draw(Library.Book b, String page, int color) throws IOException {
        Document d = Document.blank();
        d.activeLayer().bitmap.eraseColor(color);
        DocumentStore.save(d, library.file(b, page));
    }

    private int color(Library.Book b, String page) throws IOException {
        return DocumentStore.load(library.file(b, page)).activeLayer().bitmap.getPixel(5, 5);
    }

    @Test public void startsWithOneBookAndOnePage() throws IOException {
        Library.Book b = library.current();
        assertEquals(1, library.books().size());
        assertEquals(1, b.pages.size());
        assertEquals(b.pages.get(0), b.open);
        assertEquals("the same one next time", b.id, library.current().id);
    }

    @Test public void pagesKeepTheirDrawingsWhenSortedCopiedAndDeleted() throws IOException {
        Library.Book b = library.current();
        String one = b.open;
        draw(b, one, Color.RED);
        String three = library.addPage(b.id, one);
        String two = library.addPage(b.id, one);
        draw(b, three, Color.BLUE);
        assertEquals(Arrays.asList(one, two, three), library.current().pages);
        String copy = library.duplicatePage(b.id, three);
        assertEquals(Color.BLUE, color(b, copy));
        draw(b, copy, Color.GREEN);
        assertEquals("the original stays", Color.BLUE, color(b, three));
        library.movePage(b.id, copy, -1);
        library.movePage(b.id, copy, -1);
        library.movePage(b.id, one, -1);            // is the first already
        assertEquals(Arrays.asList(one, copy, two, three), library.current().pages);
        library.open(b.id, copy);
        library.deletePage(b.id, copy);
        b = library.current();
        assertEquals(Arrays.asList(one, two, three), b.pages);
        assertEquals("next to the deleted one", two, b.open);
        assertFalse(DocumentStore.exists(library.file(b, copy)));
        assertFalse(DocumentStore.thumbnailOf(library.file(b, copy)).exists());
        for (String page : b.pages) {
            library.deletePage(b.id, page);
        }
        assertEquals("never without a page", 1, library.current().pages.size());
        assertFalse(b.pages.contains(library.current().pages.get(0)));
    }

    @Test public void books() throws IOException {
        Library.Book a = library.current();
        Library.Book b = library.create("Animals / \"wild\"");
        library.open(b.id, b.open);
        assertEquals("Animals / \"wild\"", library.current().name);
        library.rename(b.id, "Zoo");
        assertEquals("Zoo", library.books().get(1).name);
        draw(b, b.open, Color.RED);
        library.delete(b.id);
        assertEquals(1, library.books().size());
        assertEquals(a.id, library.current().id);
        library.delete(a.id);
        assertEquals("a fresh one", 1, library.current().pages.size());
    }

    @Test public void theDrawingOfOldVersionsBecomesAPage() throws IOException {
        File old = new File(folder.getRoot(), "current.sketch");
        Document d = Document.blank();
        d.activeLayer().bitmap.eraseColor(Color.RED);
        DocumentStore.save(d, old);
        DocumentStore.save(d, old);         // now there is a backup too
        library.adopt(old);
        Library.Book b = library.current();
        assertEquals(1, b.pages.size());
        assertEquals(Color.RED, color(b, b.open));
        assertFalse(DocumentStore.exists(old));
        library.adopt(old);
        assertEquals("only once", 1, library.current().pages.size());
        // An old drawing that turns up later must not replace a page.
        d.activeLayer().bitmap.eraseColor(Color.BLUE);
        d.activeLayer().pixelsChanged();
        DocumentStore.save(d, old);
        library.adopt(old);
        assertEquals(2, library.current().pages.size());
        assertEquals(Color.RED, color(b, b.open));
        assertEquals(Color.BLUE, color(b, library.current().open));
    }

    @Test public void aDamagedListIsRebuiltFromThePages() throws IOException {
        Library.Book b = library.current();
        draw(b, b.open, Color.RED);
        String second = library.addPage(b.id, b.open);
        draw(b, second, Color.BLUE);
        FileOutputStream out = new FileOutputStream(new File(new File(root, b.id), "book.json"));
        out.write("{\"name\":".getBytes());
        out.close();
        Library.Book again = library.current();
        assertEquals(Arrays.asList(b.open, second), again.pages);
        assertEquals(Color.BLUE, color(again, second));
    }

    @Test public void picturesAreTurnedUprightAndKeptSmall() throws IOException {
        Bitmap b = Bitmap.createBitmap(5000, 1000, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.BLUE);
        File file = folder.newFile("p.png");
        FileOutputStream out = new FileOutputStream(file);
        b.compress(Bitmap.CompressFormat.PNG, 100, out);
        out.close();
        Bitmap read = PictureImporter.read(file);
        assertTrue(read.getWidth() + "", read.getWidth() <= 2048 && read.getWidth() >= 1024);
        Bitmap small = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888);
        small.setPixel(0, 0, Color.RED);        // the corner of the scene, top left as stored
        int[][] where = {{ExifInterface.ORIENTATION_ROTATE_90, 1, 0}, {ExifInterface.ORIENTATION_ROTATE_270, 0, 2},
                {ExifInterface.ORIENTATION_ROTATE_180, 2, 1}, {ExifInterface.ORIENTATION_FLIP_HORIZONTAL, 2, 0},
                {ExifInterface.ORIENTATION_TRANSPOSE, 0, 0}, {ExifInterface.ORIENTATION_TRANSVERSE, 1, 2}};
        for (int[] w : where) {
            Bitmap turned = PictureImporter.upright(small.copy(Bitmap.Config.ARGB_8888, true), w[0]);
            assertEquals("orientation " + w[0], Color.RED, turned.getPixel(w[1], w[2]));
        }
        try {
            PictureImporter.read(folder.newFile("empty.jpg"));
            assertTrue("must refuse", false);
        } catch (IOException expected) {
            // Good.
        }
    }

    @Test public void framesRememberHowLongTheyStay() throws IOException {
        Library.Book b = library.current();
        String one = b.open;
        draw(b, one, Color.RED);
        assertEquals(1, b.hold(one));
        library.setHold(b.id, one, 4);
        String copy = library.duplicatePage(b.id, one);
        library.rename(b.id, "Film");
        b = library.current();
        assertEquals("kept through other changes", 4, b.hold(one));
        assertEquals("a copy stays as long", 4, b.hold(copy));
        library.setHold(b.id, copy, 1);
        library.setHold(b.id, "page-unknown", 3);
        library.deletePage(b.id, one);
        b = library.current();
        assertEquals(1, b.hold(copy));
        assertEquals(1, b.hold(one));
        library.setHold(b.id, copy, 9999);
        assertEquals(Library.MAX_HOLD, library.current().hold(copy));
    }
}
