package dev.snilend.weartg;

import android.app.job.*;
import java.util.*;
import java.util.concurrent.*;

public final class UpdateJob extends JobService {
  private final Map<Integer, Future<?>> jobs = new HashMap<>();

  @Override
  public boolean onStartJob(JobParameters params) {
    int id = params.getJobId();
    jobs.put(
        id,
        Updates.worker.submit(
            () -> {
              boolean retry = Updates.run(this, Updates.AUTO);
              getMainExecutor()
                  .execute(
                      () -> {
                        if (jobs.remove(id) != null) jobFinished(params, retry);
                      });
            }));
    return true;
  }

  @Override
  public boolean onStopJob(JobParameters params) {
    Future<?> task = jobs.remove(params.getJobId());
    if (task != null) task.cancel(true);
    return true;
  }
}
