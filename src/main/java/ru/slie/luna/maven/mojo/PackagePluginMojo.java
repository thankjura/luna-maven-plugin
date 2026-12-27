package ru.slie.luna.maven.mojo;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.model.Dependency;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.archiver.Archiver;
import org.codehaus.plexus.archiver.jar.JarArchiver;
import org.codehaus.plexus.archiver.manager.ArchiverManager;
import org.codehaus.plexus.archiver.util.DefaultArchivedFileSet;
import org.codehaus.plexus.archiver.util.DefaultFileSet;
import ru.slie.luna.maven.HostDependencyPolicy;
import ru.slie.luna.maven.I18nResolver;

import javax.inject.Inject;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Mojo(name = "luna-package", defaultPhase = LifecyclePhase.PACKAGE, threadSafe = true, requiresDependencyResolution = ResolutionScope.RUNTIME)
public class PackagePluginMojo extends AbstractMojo {
    private static final List<String> DEFAULT_DEPENDENCY_EXCLUDES = List.of(
            "META-INF/MANIFEST.MF",
            "META-INF/*.SF",
            "META-INF/*.DSA",
            "META-INF/*.RSA"
    );

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    @Parameter(property = "luna.skipDependencyValidation", defaultValue = "false")
    private boolean skipDependencyValidation;

    @Parameter
    private List<String> allowedBundledDependencies;

    /**
     * Ant-style glob patterns of files to exclude from the packaged plugin JAR
     * (for example, {@code **&#47;*.map} to omit frontend source maps).
     */
    @Parameter(property = "luna.package.excludes")
    private List<String> excludes;

    @Inject
    private ArchiverManager archiverManager;

    private final I18nResolver i18n = new I18nResolver();

    @Override
    public void execute() throws MojoExecutionException {
        getLog().info("current project: " + project.getArtifactId());
        getLog().info("current project: " + project.getId());

        if (!skipDependencyValidation) {
            List<Dependency> violations = HostDependencyPolicy.findDirectHostDependencies(project, allowedBundledDependencies);
            if (!violations.isEmpty()) {
                throw new MojoExecutionException(
                        i18n.t("luna.dependencies.host_provided_error", HostDependencyPolicy.formatDirectViolations(violations))
                );
            }
        }

        getLog().info(i18n.t("luna.package.start_package"));

        File outputJar = new File(project.getBuild().getDirectory(), project.getBuild().getFinalName() + ".jar");

        try {
            JarArchiver jarArchiver = (JarArchiver) archiverManager.getArchiver("jar");

            jarArchiver.setDestFile(outputJar);
            jarArchiver.setRecompressAddedZips(true);
            jarArchiver.setDuplicateBehavior(Archiver.DUPLICATES_SKIP);

            List<String> normalizedExcludes = normalizeExcludes(excludes);
            if (!normalizedExcludes.isEmpty()) {
                getLog().info(i18n.t("luna.package.excludes", String.join(", ", normalizedExcludes)));
            }

            DefaultFileSet classes = new DefaultFileSet();
            classes.setDirectory(new File(project.getBuild().getOutputDirectory()));
            classes.setIncludingEmptyDirectories(false);
            if (!normalizedExcludes.isEmpty()) {
                classes.setExcludes(normalizedExcludes.toArray(String[]::new));
            }
            jarArchiver.addFileSet(classes);

            String[] dependencyExcludes = mergeExcludes(DEFAULT_DEPENDENCY_EXCLUDES, normalizedExcludes);

            for (Artifact artifact: project.getArtifacts()) {
                if (Artifact.SCOPE_TEST.equals(artifact.getScope()) || Artifact.SCOPE_PROVIDED.equals(artifact.getScope())) {
                    continue;
                }

                if ("pom".equals(artifact.getType()) || "pom".equals(artifact.getArtifactHandler().getExtension())) {
                    continue;
                }

                if (!skipDependencyValidation
                        && HostDependencyPolicy.shouldExcludeFromBundle(artifact, allowedBundledDependencies)) {
                    String trail = HostDependencyPolicy.formatDependencyTrail(artifact);
                    if (trail.isEmpty()) {
                        getLog().warn(i18n.t("luna.package.exclude_host_dependency_no_trail", artifact.getId()));
                    } else {
                        getLog().warn(i18n.t("luna.package.exclude_host_dependency", artifact.getId(), trail));
                    }
                    continue;
                }

                File file = artifact.getFile();
                if (file != null && file.isFile()) {
                    getLog().info(i18n.t("luna.package.add_dependency", artifact.getId()));
                    DefaultArchivedFileSet fileSet = new DefaultArchivedFileSet(file);
                    fileSet.setIncludingEmptyDirectories(false);
                    fileSet.setExcludes(dependencyExcludes);
                    jarArchiver.addArchivedFileSet(fileSet);
                }
            }

            jarArchiver.createArchive();
            project.getArtifact().setFile(outputJar);
            getLog().info(i18n.t("luna.package.success", outputJar.getAbsolutePath()));
        } catch (Exception e) {
            throw new MojoExecutionException(i18n.t("luna.package.error"), e);
        }
    }

    private static List<String> normalizeExcludes(List<String> rawExcludes) {
        if (rawExcludes == null || rawExcludes.isEmpty()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String raw : rawExcludes) {
            if (raw == null) {
                continue;
            }
            String trimmed = raw.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    private static String[] mergeExcludes(List<String> base, List<String> extra) {
        if (extra.isEmpty()) {
            return base.toArray(String[]::new);
        }
        Set<String> merged = new LinkedHashSet<>(base);
        merged.addAll(extra);
        return merged.toArray(String[]::new);
    }
}
