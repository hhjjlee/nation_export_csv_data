package com.ireum.renamer;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** 사진 보관함이 바뀌면 깨어나 새 사진을 세고, 다음 변화를 위해 다시 걸어 둔다. */
public final class FolderWatchJob extends JobService {
    @Override public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            try {
                FolderWatch.check(getApplicationContext());
            } finally {
                FolderWatch.schedule(getApplicationContext());
                jobFinished(params, false);
            }
        }, "folder-watch").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        return false;
    }
}
