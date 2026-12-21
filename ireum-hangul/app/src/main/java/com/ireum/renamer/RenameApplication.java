package com.ireum.renamer;

import android.app.Application;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public final class RenameApplication extends Application {
    private RenameSession session;
    private OperationService service;
    private boolean launchRequested;
    private List<Uri> albumSelection = Collections.emptyList();
    private Map<Uri, String> albumNames = Collections.emptyMap();

    @Override public void onCreate() {
        super.onCreate();
        FolderWatch.schedule(this);
    }

    RenameSession session() {
        if (session == null) {
            session = new RenameSession(this);
            session.backgroundListener = this::operationChanged;
        }
        return session;
    }

    // An entire album can exceed the Binder transaction limit for activity results.
    void setAlbumSelection(List<Uri> selection, Map<Uri, String> names) {
        albumSelection = new ArrayList<>(selection);
        albumNames = names;
    }

    void importAlbumSelection() {
        session().select(albumSelection, albumNames);
        albumSelection = Collections.emptyList();
        albumNames = Collections.emptyMap();
    }

    private void operationChanged() {
        if (service != null) {
            service.refresh();
            return;
        }
        if (!OperationService.hasWork(session)) {
            launchRequested = false;
            return;
        }
        if (launchRequested) {
            return;
        }
        launchRequested = true;
        Intent intent = new Intent(this, OperationService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
        } catch (IllegalStateException | SecurityException error) {
            // A manufacturer may restrict background starts. Continue the user-initiated job.
            Log.w("RenameApplication", "Background service unavailable", error);
        }
    }

    void attach(OperationService running) {
        service = running;
        launchRequested = true;
    }

    void detach(OperationService running) {
        if (service == running) {
            service = null;
            launchRequested = OperationService.hasWork(session);
        }
    }
}
