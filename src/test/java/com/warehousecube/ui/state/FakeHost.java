package com.warehousecube.ui.state;

import java.util.ArrayList;
import java.util.List;

/** A window that is not there: it writes down what it was asked and hands over the file it was given. */
public final class FakeHost implements Host {
    private final Loop loop;
    public FileRef file;
    public boolean dark;
    public RuntimeException printFailure;
    public final List<String> accepts = new ArrayList<>();
    public final List<String> downloads = new ArrayList<>();
    public final List<String> printed = new ArrayList<>();
    public final List<Boolean> themes = new ArrayList<>();

    public FakeHost(Loop loop) {
        this.loop = loop;
    }

    @Override
    public Promise<FileRef> pickFile(String accept) {
        accepts.add(accept);
        return Promise.resolved(loop, file);
    }

    @Override
    public void download(String url) {
        downloads.add(url);
    }

    @Override
    public void print(String html) {
        if (printFailure != null) {
            throw printFailure;
        }
        printed.add(html);
    }

    @Override
    public boolean prefersDark() {
        return dark;
    }

    @Override
    public void applyTheme(boolean d) {
        themes.add(d);
    }
}
