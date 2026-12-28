package ru.slie.luna.maven;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.model.Dependency;
import org.apache.maven.project.MavenProject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Defines which Maven coordinates are provided by the Luna host runtime and
 * validates/filters plugin dependencies against that contract.
 */
public final class HostDependencyPolicy {
    private static final Set<String> HOST_GROUP_IDS = Set.of(
            "ru.slie.luna",
            "org.springframework",
            "org.springframework.security",
            "org.springframework.session",
            "org.springframework.ai",
            "org.springframework.ldap",
            "org.hibernate.orm",
            "com.blazebit",
            "org.apache.lucene",
            "org.slf4j",
            "org.apache.logging.log4j",
            "tools.jackson",
            "tools.jackson.core",
            "tools.jackson.dataformat",
            "jakarta.servlet",
            "jakarta.persistence",
            "jakarta.transaction",
            "jakarta.annotation",
            "jakarta.mail",
            "org.eclipse.angus"
    );

    private static final Set<String> HOST_ARTIFACTS = Set.of(
            "com.fasterxml.jackson.core:jackson-annotations",
            "org.apache.commons:commons-lang3",
            "org.postgresql:postgresql",
            "com.zaxxer:HikariCP",
            "com.github.ben-manes.caffeine:caffeine",
            "com.github.ben-manes.caffeine:jcache",
            "org.jsoup:jsoup",
            "it.unimi.dsi:fastutil",
            "org.apache.velocity:velocity-engine-core",
            "org.commonmark:commonmark",
            "org.antlr:antlr4-runtime",
            "com.twelvemonkeys.imageio:imageio-webp",
            "com.github.weisj:jsvg",
            "io.swagger.core.v3:swagger-annotations-jakarta",
            "org.dhatim:fastexcel",
            "com.github.rzymek:opczip"
    );

    private HostDependencyPolicy() {
    }

    public static boolean isHostProvided(String groupId, String artifactId) {
        if (groupId == null || groupId.isBlank()) {
            return false;
        }
        if (HOST_GROUP_IDS.contains(groupId)) {
            return true;
        }
        return artifactId != null && HOST_ARTIFACTS.contains(groupId + ":" + artifactId);
    }

    public static boolean isAllowed(String groupId, String artifactId, Collection<String> allowedDependencies) {
        if (allowedDependencies == null || allowedDependencies.isEmpty() || groupId == null) {
            return false;
        }
        String ga = artifactId != null ? groupId + ":" + artifactId : groupId;
        for (String raw : allowedDependencies) {
            if (raw == null) {
                continue;
            }
            String entry = raw.trim();
            if (entry.isEmpty()) {
                continue;
            }
            if (entry.equals(ga) || entry.equals(groupId) || entry.equals(groupId + ":*")) {
                return true;
            }
        }
        return false;
    }

    public static boolean isBundledScope(String scope) {
        if (scope == null || scope.isBlank()) {
            return true;
        }
        return Artifact.SCOPE_COMPILE.equals(scope) || Artifact.SCOPE_RUNTIME.equals(scope);
    }

    public static List<Dependency> findDirectHostDependencies(MavenProject project, Collection<String> allowedDependencies) {
        List<Dependency> violations = new ArrayList<>();
        List<Dependency> dependencies = project.getDependencies();
        if (dependencies == null) {
            return violations;
        }
        for (Dependency dep : dependencies) {
            if ("pom".equals(dep.getType())) {
                continue;
            }
            if (!isBundledScope(dep.getScope())) {
                continue;
            }
            if (isHostProvided(dep.getGroupId(), dep.getArtifactId())
                    && !isAllowed(dep.getGroupId(), dep.getArtifactId(), allowedDependencies)) {
                violations.add(dep);
            }
        }
        return violations;
    }

    public static boolean shouldExcludeFromBundle(Artifact artifact, Collection<String> allowedDependencies) {
        if (artifact == null) {
            return false;
        }
        return isHostProvided(artifact.getGroupId(), artifact.getArtifactId())
                && !isAllowed(artifact.getGroupId(), artifact.getArtifactId(), allowedDependencies);
    }

    public static String formatDirectViolations(List<Dependency> violations) {
        StringBuilder sb = new StringBuilder();
        for (Dependency dep : violations) {
            if (!sb.isEmpty()) {
                sb.append('\n');
            }
            String scope = (dep.getScope() == null || dep.getScope().isBlank()) ? Artifact.SCOPE_COMPILE : dep.getScope();
            String version = (dep.getVersion() == null || dep.getVersion().isBlank()) ? "?" : dep.getVersion();
            sb.append("  - ")
                    .append(dep.getGroupId())
                    .append(':')
                    .append(dep.getArtifactId())
                    .append(':')
                    .append(version)
                    .append(" (scope=")
                    .append(scope)
                    .append(')');
        }
        return sb.toString();
    }

    public static String formatDependencyTrail(Artifact artifact) {
        if (artifact == null) {
            return "";
        }
        List<String> trail = artifact.getDependencyTrail();
        if (trail == null || trail.isEmpty()) {
            return "";
        }
        return String.join(" -> ", trail);
    }
}
