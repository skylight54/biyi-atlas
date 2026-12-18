package com.biyi.atlas.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/** Tracks the working model, its saved draft, and the independent release file. */
final class ModelWorkspaceStatus {
    enum Draft { NONE, UNSAVED, SAVED }
    enum Release { NONE, CURRENT, OLDER, CHECKING, UNKNOWN }

    private long revision, savedRevision;
    private boolean draft, release;
    private CompletableFuture<Release> comparison = CompletableFuture.completedFuture(Release.CURRENT);

    void inspect(Path draftFile, Path releaseFile) {
        saved(revision, draftFile, releaseFile);
    }

    void saved(long snapshot, Path draftFile, Path releaseFile) {
        savedRevision = snapshot;
        draft = Files.isRegularFile(draftFile);
        release = Files.isRegularFile(releaseFile);
        comparison = !draft || !release ? CompletableFuture.completedFuture(Release.CURRENT) :
                CompletableFuture.supplyAsync(() -> {
                    try { return Files.mismatch(draftFile, releaseFile) == -1 ? Release.CURRENT : Release.OLDER; }
                    catch (IOException ex) { return Release.UNKNOWN; }
                });
    }

    void edited() { revision++; }
    long revision() { return revision; }

    void released(long snapshot) {
        savedRevision = snapshot;
        release = draft = true;
        comparison = CompletableFuture.completedFuture(Release.CURRENT);
    }

    Draft draft() { return revision != savedRevision ? Draft.UNSAVED : draft ? Draft.SAVED : Draft.NONE; }

    Release release() {
        if (!release) return Release.NONE;
        if (revision != savedRevision) return Release.OLDER;
        return comparison.getNow(Release.CHECKING);
    }
}
