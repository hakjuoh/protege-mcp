package io.github.hakjuoh.protege_mcp.external;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Canonical owner-home roots for provider configuration, credentials, and cache state. */
final class ProviderLocalPaths {

    private ProviderLocalPaths() { }

    static Path providersLocation() throws ProviderFailure {
        String home = System.getProperty("user.home");
        if (home == null || home.isBlank()) {
            throw new ProviderFailure("provider_store_invalid",
                    "Owner home directory is unavailable", false);
        }
        try {
            Path homePath = Path.of(home);
            Path realHome = Files.isSymbolicLink(homePath)
                    ? homePath.toRealPath(LinkOption.NOFOLLOW_LINKS)
                    : homePath.toRealPath();
            return realHome.resolve(".protege-mcp").resolve("providers");
        } catch (IOException | IllegalArgumentException invalid) {
            throw new ProviderFailure("provider_store_invalid",
                    "Owner home directory is invalid", false);
        }
    }

    static Path providers() throws ProviderFailure {
        Path root = providersLocation();
        Path application = OwnerOnlyFiles.prepareDirectory(root.getParent());
        return OwnerOnlyFiles.prepareDirectory(application.resolve(root.getFileName()));
    }

    static Path credentialsLocation() throws ProviderFailure {
        return providersLocation().resolve("credentials");
    }

    static Path credentials() throws ProviderFailure {
        return OwnerOnlyFiles.prepareDirectory(providers().resolve("credentials"));
    }

    static Path cache() throws ProviderFailure {
        return OwnerOnlyFiles.prepareDirectory(providers().resolve("cache"));
    }
}
