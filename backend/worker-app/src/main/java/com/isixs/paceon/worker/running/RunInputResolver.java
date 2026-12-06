package com.isixs.paceon.worker.running;

import java.io.IOException;
import java.util.Optional;

public interface RunInputResolver {
    Optional<RunInputReference> resolve(RunEndedEvent event) throws IOException;
}
