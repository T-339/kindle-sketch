package com.terry.sketchpad.storage;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The sketchbooks: one folder each, with book.json (name and order of the
 * pages) and one file per page. A page without a file is an empty page.
 *
 * Nothing is kept in memory, so every screen always sees the same state.
 */
public final class Library {
    /** One queue for the whole app, so that saves and other file work can never overlap. */
    public static final ExecutorService QUEUE = Executors.newSingleThreadExecutor();

    public static final class Book {
        public final String id;
        public String name;
        public final List<String> pages = new ArrayList<String>();
        /** The page last worked on. */
        public String open;
        private final Map<String, Integer> holds = new HashMap<String, Integer>();

        /** For how many frames of a film the page stays. */
        public int hold(String page) {
            Integer n = holds.get(page);
            return n == null ? 1 : n;
        }

        Book(String id) {
            this.id = id;
        }
    }

    public static final int MAX_HOLD = 24;
    private static final String FIRST_NAME = "My sketchbook";
    private final File root;

    public Library(File root) {
        this.root = root;
    }

    /** Waits until everything queued so far is on the flash storage. */
    public static void waitForQueue() {
        try {
            QUEUE.submit(new Callable<Void>() {
                @Override public Void call() {
                    return null;
                }
            }).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ----- reading -----

    /** All sketchbooks, oldest first; there is always at least one. */
    public synchronized List<Book> books() throws IOException {
        List<Book> all = new ArrayList<Book>();
        String[] names = root.list();
        if (names != null) {
            Arrays.sort(names);
            for (String name : names) {
                if (name.startsWith("book-") && new File(root, name).isDirectory()) {
                    all.add(read(name));
                }
            }
        }
        if (all.isEmpty()) {
            all.add(create(FIRST_NAME));
        }
        return all;
    }

    /** The sketchbook last worked in. */
    public synchronized Book current() throws IOException {
        List<Book> all = books();
        String id = null;
        try {
            id = text(new File(root, "current"));
        } catch (IOException none) {
            // The first one, then.
        }
        for (Book b : all) {
            if (b.id.equals(id)) {
                return b;
            }
        }
        return all.get(0);
    }

    public File file(Book book, String page) {
        return new File(new File(root, book.id), page + ".sketch");
    }

    private Book read(String id) throws IOException {
        Book b = new Book(id);
        File folder = new File(root, id);
        try {
            JSONObject json = new JSONObject(text(new File(folder, "book.json")));
            b.name = json.getString("name");
            b.open = json.optString("open");
            JSONArray pages = json.getJSONArray("pages");
            for (int i = 0; i < pages.length(); i++) {
                b.pages.add(pages.getString(i));
            }
            JSONObject holds = json.optJSONObject("holds");
            for (String page : b.pages) {
                int n = holds == null ? 1 : holds.optInt(page, 1);
                if (n > 1) {
                    b.holds.put(page, Math.min(MAX_HOLD, n));
                }
            }
        } catch (JSONException e) {
            recover(b, folder);
        } catch (IOException e) {
            recover(b, folder);
        }
        if (b.pages.isEmpty()) {
            b.pages.add(freePage(b));
            write(b);
        }
        if (!b.pages.contains(b.open)) {
            b.open = b.pages.get(0);
        }
        return b;
    }

    /** Without a readable book.json the pages themselves still tell what is there. */
    private static void recover(Book b, File folder) {
        b.name = "Recovered sketchbook";
        b.pages.clear();
        String[] files = folder.list();
        if (files != null) {
            Arrays.sort(files);
            for (String f : files) {
                String page = f.replaceAll("\\.sketch(\\.bak)?$", "");
                if (!page.equals(f) && !b.pages.contains(page)) {
                    b.pages.add(page);
                }
            }
        }
    }

    // ----- sketchbooks -----

    public synchronized Book create(String name) throws IOException {
        long n = System.currentTimeMillis();
        while (new File(root, "book-" + n).exists()) {
            n++;
        }
        Book b = new Book("book-" + n);
        if (!new File(root, b.id).mkdirs()) {
            throw new IOException("could not create the sketchbook");
        }
        b.name = name;
        b.pages.add(freePage(b));
        b.open = b.pages.get(0);
        write(b);
        return b;
    }

    public synchronized void rename(String id, String name) throws IOException {
        Book b = read(id);
        b.name = name;
        write(b);
    }

    public synchronized void delete(String id) throws IOException {
        File folder = new File(root, id);
        File[] files = folder.listFiles();
        if (files != null) {
            for (File f : files) {
                if (!f.delete()) {
                    throw new IOException("could not delete " + f.getName());
                }
            }
        }
        if (!folder.delete()) {
            throw new IOException("could not delete the sketchbook");
        }
    }

    // ----- pages -----

    /** Remembers where the user is. */
    public synchronized void open(String id, String page) throws IOException {
        Book b = read(id);
        if (b.pages.contains(page) && !page.equals(b.open)) {
            b.open = page;
            write(b);
        }
        put(new File(root, "current"), id);
    }

    /** Adds an empty page after the given one and returns its name. */
    public synchronized String addPage(String id, String after) throws IOException {
        Book b = read(id);
        String page = freePage(b);
        b.pages.add(b.pages.indexOf(after) + 1, page);
        write(b);
        return page;
    }

    public synchronized String duplicatePage(String id, String page) throws IOException {
        Book b = read(id);
        String copy = freePage(b);
        File from = file(b, page), to = file(b, copy);
        if (from.exists()) {
            copy(from, to);
            if (DocumentStore.thumbnailOf(from).exists()) {
                copy(DocumentStore.thumbnailOf(from), DocumentStore.thumbnailOf(to));
            }
        }
        b.pages.add(b.pages.indexOf(page) + 1, copy);
        if (b.holds.containsKey(page)) {
            b.holds.put(copy, b.holds.get(page));
        }
        write(b);
        return copy;
    }

    /** A sketchbook that loses its last page gets a new empty one. */
    public synchronized void deletePage(String id, String page) throws IOException {
        Book b = read(id);
        int at = b.pages.indexOf(page);
        if (at < 0) {
            return;
        }
        b.pages.remove(at);
        b.holds.remove(page);
        if (b.pages.isEmpty()) {
            b.pages.add(freePage(b));
        }
        if (page.equals(b.open)) {
            b.open = b.pages.get(Math.min(at, b.pages.size() - 1));
        }
        write(b);       // first, so that a page in the list always has its file
        DocumentStore.delete(file(b, page));
    }

    /** @param by +1 moves the page one place towards the end, -1 towards the start */
    public synchronized void movePage(String id, String page, int by) throws IOException {
        Book b = read(id);
        int at = b.pages.indexOf(page), to = at + by;
        if (at >= 0 && to >= 0 && to < b.pages.size()) {
            b.pages.add(to, b.pages.remove(at));
            write(b);
        }
    }

    public synchronized void setHold(String id, String page, int frames) throws IOException {
        Book b = read(id);
        if (b.pages.contains(page)) {
            b.holds.remove(page);
            if (frames > 1) {
                b.holds.put(page, Math.min(MAX_HOLD, frames));
            }
            write(b);
        }
    }

    /** Takes in the single drawing of versions up to 0.6. */
    public synchronized void adopt(File old) throws IOException {
        if (!DocumentStore.exists(old)) {
            return;
        }
        Book b = current();
        String page = b.open;
        if (DocumentStore.exists(file(b, page))) {
            page = addPage(b.id, b.pages.get(b.pages.size() - 1));
        }
        DocumentStore.move(old, file(b, page));
        open(b.id, page);
    }

    private String freePage(Book b) {
        long n = System.currentTimeMillis();
        while (b.pages.contains("page-" + n) || DocumentStore.exists(file(b, "page-" + n))) {
            n++;
        }
        return "page-" + n;
    }

    // ----- files -----

    private void write(Book b) throws IOException {
        try {
            JSONObject json = new JSONObject().put("format", 1)
                    .put("name", b.name).put("open", b.open).put("pages", new JSONArray(b.pages));
            if (!b.holds.isEmpty()) {
                json.put("holds", new JSONObject(b.holds));
            }
            put(new File(new File(root, b.id), "book.json"), json.toString());
        } catch (JSONException e) {
            throw new IOException("could not describe the sketchbook", e);
        }
    }

    /** Writes beside the old file and swaps, so that there is always a whole one. */
    private static void put(File file, String text) throws IOException {
        File temporary = new File(file.getPath() + ".tmp");
        FileOutputStream out = new FileOutputStream(temporary);
        try {
            out.write(text.getBytes("UTF-8"));
            out.getFD().sync();
        } finally {
            out.close();
        }
        if (!temporary.renameTo(file)) {
            throw new IOException("could not write " + file.getName());
        }
    }

    private static String text(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        pour(new FileInputStream(file), out);
        return out.toString("UTF-8");
    }

    private static void copy(File from, File to) throws IOException {
        FileOutputStream out = new FileOutputStream(to);
        try {
            pour(new FileInputStream(from), out);
            out.getFD().sync();
        } finally {
            out.close();
        }
    }

    static void pour(java.io.InputStream in, java.io.OutputStream out) throws IOException {
        try {
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
        } finally {
            in.close();
        }
    }
}
