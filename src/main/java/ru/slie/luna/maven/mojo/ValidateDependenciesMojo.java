package ru.slie.luna.maven.mojo;

import org.apache.maven.model.Dependency;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import ru.slie.luna.maven.HostDependencyPolicy;
import ru.slie.luna.maven.I18nResolver;

import java.util.List;

/**
 * Validates that direct dependencies provided by the Luna host are declared with
 * {@code provided} (or {@code test}) scope instead of being bundled into the plugin jar.
 */
@Mojo(name = "validate-dependencies", defaultPhase = LifecyclePhase.VALIDATE, threadSafe = true)
public class ValidateDependenciesMojo extends AbstractMojo {
    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    @Parameter(property = "luna.skipDependencyValidation", defaultValue = "false")
    private boolean skipDependencyValidation;

    @Parameter
    private List<String> allowedBundledDependencies;

    private final I18nResolver i18n = new I18nResolver();

    @Override
    public void execute() throws MojoExecutionException {
        if (skipDependencyValidation) {
            return;
        }
        List<Dependency> violations = HostDependencyPolicy.findDirectHostDependencies(project, allowedBundledDependencies);
        if (!violations.isEmpty()) {
            throw new MojoExecutionException(
                    i18n.t("luna.dependencies.host_provided_error", HostDependencyPolicy.formatDirectViolations(violations))
            );
        }
    }
}
