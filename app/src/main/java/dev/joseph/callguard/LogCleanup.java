package dev.joseph.callguard;

import android.app.job.JobParameters;
import android.app.job.JobService;

public final class LogCleanup extends JobService {
    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(
                        () -> {
                            try {
                                new AttemptLog(this).prune();
                                jobFinished(params, false);
                            } catch (RuntimeException unavailable) {
                                jobFinished(params, true);
                            }
                        },
                        "attempt-cleanup")
                .start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
