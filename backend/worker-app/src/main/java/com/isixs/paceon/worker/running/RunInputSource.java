package com.isixs.paceon.worker.running;

import java.io.IOException;
import java.util.Optional;

public interface RunInputSource {
    Optional<CommittedRunInput> load(RunInputReference reference) throws IOException;
}
