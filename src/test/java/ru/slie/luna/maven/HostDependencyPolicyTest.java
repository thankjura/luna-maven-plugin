package ru.slie.luna.maven;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.DefaultArtifact;
import org.apache.maven.artifact.handler.DefaultArtifactHandler;
import org.apache.maven.model.Dependency;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import ru.slie.luna.maven.mojo.ValidateDependenciesMojo;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HostDependencyPolicyTest {

    private static Dependency dep(String groupId, String artifactId, String version, String scope) {
        Dependency d = new Dependency();
        d.setGroupId(groupId);
        d.setArtifactId(artifactId);
        d.setVersion(version);
        d.setScope(scope);
        return d;
    }

    private static Artifact artifact(String groupId, String artifactId, String version, String scope) {
        return new DefaultArtifact(groupId, artifactId, version, scope, "jar", null, new DefaultArtifactHandler("jar"));
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void flagsDirectHostDependenciesInBundledScopes() {
        MavenProject project = new MavenProject();
        project.setDependencies(List.of(
                dep("org.springframework", "spring-core", "7.1.0", null),
                dep("ru.slie.luna", "luna-api", "4.0.0-SNAPSHOT", "compile"),
                dep("org.hibernate.orm", "hibernate-core", "7.4.18.Final", "runtime"),
                dep("org.apache.commons", "commons-lang3", "3.22.0", "compile")
        ));

        List<Dependency> violations = HostDependencyPolicy.findDirectHostDependencies(project, List.of());
        assertEquals(4, violations.size());
    }

    @Test
    void treatsFastexcelAndOpczipAsHostProvided() throws Exception {
        MavenProject project = new MavenProject();
        project.setDependencies(List.of(
                dep("org.dhatim", "fastexcel", "0.20.4", "compile"),
                dep("com.github.rzymek", "opczip", "1.2.0", "runtime")
        ));

        List<Dependency> violations = HostDependencyPolicy.findDirectHostDependencies(project, List.of());
        assertEquals(2, violations.size());
        assertTrue(HostDependencyPolicy.shouldExcludeFromBundle(artifact("org.dhatim", "fastexcel", "0.20.4", "compile"), List.of()));
        assertTrue(HostDependencyPolicy.shouldExcludeFromBundle(artifact("com.github.rzymek", "opczip", "1.2.0", "runtime"), List.of()));

        MavenProject providedProject = new MavenProject();
        providedProject.setDependencies(List.of(
                dep("org.dhatim", "fastexcel", "0.20.4", "provided"),
                dep("com.github.rzymek", "opczip", "1.2.0", "provided")
        ));
        ValidateDependenciesMojo mojo = new ValidateDependenciesMojo();
        setField(mojo, "project", providedProject);
        assertDoesNotThrow(mojo::execute);
    }

    @Test
    void validateMojoThrowsOnCompileScopeSpringCore() throws Exception {
        MavenProject project = new MavenProject();
        project.setDependencies(List.of(
                dep("org.springframework", "spring-core", "7.1.0", "compile")
        ));

        ValidateDependenciesMojo mojo = new ValidateDependenciesMojo();
        setField(mojo, "project", project);

        MojoExecutionException ex = assertThrows(MojoExecutionException.class, mojo::execute);
        assertTrue(ex.getMessage().contains("org.springframework:spring-core:7.1.0"), ex.getMessage());
        assertTrue(ex.getMessage().contains("provided"), ex.getMessage());
    }

    @Test
    void allowsProvidedAndTestHostDependencies() throws Exception {
        MavenProject project = new MavenProject();
        project.setDependencies(List.of(
                dep("org.springframework", "spring-core", "7.1.0", "provided"),
                dep("ru.slie.luna", "luna-api", "4.0.0-SNAPSHOT", "provided"),
                dep("org.hibernate.orm", "hibernate-core", "7.4.18.Final", "provided"),
                dep("org.apache.commons", "commons-lang3", "3.22.0", "provided"),
                dep("org.slf4j", "slf4j-simple", "2.0.20", "test")
        ));

        ValidateDependenciesMojo mojo = new ValidateDependenciesMojo();
        setField(mojo, "project", project);

        assertDoesNotThrow(mojo::execute);
    }

    @Test
    void allowsNonHostThirdPartyDependencies() {
        MavenProject project = new MavenProject();
        project.setDependencies(List.of(
                dep("org.apache.commons", "commons-csv", "1.14.0", "compile"),
                dep("commons-io", "commons-io", "2.22.0", "compile"),
                dep("org.apache.groovy", "groovy", "5.1.4", "compile")
        ));

        assertTrue(HostDependencyPolicy.findDirectHostDependencies(project, List.of()).isEmpty());
        assertFalse(HostDependencyPolicy.shouldExcludeFromBundle(artifact("org.apache.commons", "commons-csv", "1.14.0", "compile"), List.of()));
        assertFalse(HostDependencyPolicy.shouldExcludeFromBundle(artifact("commons-io", "commons-io", "2.22.0", "compile"), List.of()));
        assertFalse(HostDependencyPolicy.shouldExcludeFromBundle(artifact("org.apache.groovy", "groovy", "5.1.4", "compile"), List.of()));
    }

    @Test
    void supportsAllowedBundledDependenciesExactAndWildcard() throws Exception {
        MavenProject project = new MavenProject();
        project.setDependencies(List.of(
                dep("org.jsoup", "jsoup", "1.24.1", "compile"),
                dep("org.springframework", "spring-core", "7.1.0", "compile")
        ));

        ValidateDependenciesMojo mojo = new ValidateDependenciesMojo();
        setField(mojo, "project", project);
        setField(mojo, "allowedBundledDependencies", List.of("org.jsoup:jsoup", "org.springframework:*"));

        assertDoesNotThrow(mojo::execute);
        assertFalse(HostDependencyPolicy.shouldExcludeFromBundle(
                artifact("org.jsoup", "jsoup", "1.24.1", "compile"),
                List.of("org.jsoup:jsoup")
        ));
    }

    @Test
    void skipFlagDisablesValidation() throws Exception {
        MavenProject project = new MavenProject();
        project.setDependencies(List.of(
                dep("org.springframework", "spring-core", "7.1.0", "compile")
        ));

        ValidateDependenciesMojo mojo = new ValidateDependenciesMojo();
        setField(mojo, "project", project);
        setField(mojo, "skipDependencyValidation", true);

        assertDoesNotThrow(mojo::execute);
    }

    @Test
    void excludesTransitiveHostArtifactsFromBundle() {
        assertTrue(HostDependencyPolicy.shouldExcludeFromBundle(artifact("org.slf4j", "slf4j-api", "2.0.20", "compile"), List.of()));
        assertTrue(HostDependencyPolicy.shouldExcludeFromBundle(artifact("org.apache.commons", "commons-lang3", "3.22.0", "runtime"), List.of()));
        assertTrue(HostDependencyPolicy.shouldExcludeFromBundle(artifact("org.springframework", "spring-core", "7.1.0", "compile"), List.of()));
        assertTrue(HostDependencyPolicy.shouldExcludeFromBundle(artifact("tools.jackson.core", "jackson-databind", "3.3.1", "compile"), List.of()));
    }
}
