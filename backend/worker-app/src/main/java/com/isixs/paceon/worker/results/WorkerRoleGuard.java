package com.isixs.paceon.worker.results;

import java.util.Arrays;
import java.util.Set;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public final class WorkerRoleGuard {
    public WorkerRoleGuard(Environment environment) {
        verify(Set.copyOf(Arrays.asList(environment.getActiveProfiles())));
    }
    public static void verify(Set<String> profiles) {
        Set<String> legacy = Set.of("raw-ended-worker-local", "raw-ended-worker-dev", "ended-worker-local", "ended-worker-dev");
        Set<String> service = Set.of("service-worker-local", "service-worker-dev");
        long serviceProfiles = profiles.stream().filter(service::contains).count();
        if (serviceProfiles > 1) {
            throw new IllegalStateException("Choose exactly one service worker profile");
        }
        if (serviceProfiles == 1 && (profiles.contains("result-worker-local") || profiles.stream().anyMatch(legacy::contains))) {
            throw new IllegalStateException("The service worker exclusively owns analysis and result persistence");
        }
        if (profiles.contains("result-worker-local") && profiles.stream().anyMatch(legacy::contains)) {
            throw new IllegalStateException("Choose result-worker-local OR a legacy analysis profile, never both");
        }
    }
}
