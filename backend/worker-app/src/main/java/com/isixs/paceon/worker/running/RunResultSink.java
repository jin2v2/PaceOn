package com.isixs.paceon.worker.running;

import java.io.IOException;

public interface RunResultSink {
    /** Return only after durable idempotent staging; future DB writer must replace this boundary. */
    void stage(RunEndedEvent event, PostgresDraft draft) throws IOException;
}
