package ru.slie.luna.maven.mojo;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.DefaultArtifact;
import org.apache.maven.artifact.handler.DefaultArtifactHandler;
import org.apache.maven.model.Build;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.archiver.manager.ServiceLoaderArchiverManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackagePluginMojoTest {
    @TempDir
    Path tempDir;

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void writeFile(Path base, String relativePath, String content) throws IOException {
        Path file = base.resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static void addJarEntry(JarOutputStream jos, String name, String content) throws IOException {
        jos.putNextEntry(new JarEntry(name));
        jos.write(content.getBytes(StandardCharsets.UTF_8));
        jos.closeEntry();
    }

    private MavenProject prepareProject() throws IOException {
        Path targetDir = Files.createDirectories(tempDir.resolve("target"));
        Path classesDir = Files.createDirectories(targetDir.resolve("classes"));

        writeFile(classesDir, "luna-plugin.yaml", "key: ru.example.test\n");
        writeFile(classesDir, "root.map", "{}");
        writeFile(classesDir, "frontend/App.js", "export default {};");
        writeFile(classesDir, "frontend/App.js.map", "{}");
        writeFile(classesDir, "frontend/chunks/chunk.js", "export const x = 1;");
        writeFile(classesDir, "frontend/chunks/chunk.js.map", "{}");
        writeFile(classesDir, "ru/example/Plugin.class", "class");

        Path depJar = tempDir.resolve("dep.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(depJar))) {
            addJarEntry(jos, "META-INF/DUMMY.SF", "sig");
            addJarEntry(jos, "dep/Helper.class", "helper");
            addJarEntry(jos, "dep/lib.js", "export const y = 2;");
            addJarEntry(jos, "dep/lib.js.map", "{}");
        }

        Artifact depArtifact = new DefaultArtifact(
                "org.example", "helper", "1.0.0", "compile", "jar", null, new DefaultArtifactHandler("jar")
        );
        depArtifact.setFile(depJar.toFile());

        Build build = new Build();
        build.setDirectory(targetDir.toString());
        build.setOutputDirectory(classesDir.toString());
        build.setFinalName("test-plugin-1.0.0");

        MavenProject project = new MavenProject();
        project.setBuild(build);
        project.setArtifact(new DefaultArtifact(
                "ru.example", "test-plugin", "1.0.0", null, "jar", null, new DefaultArtifactHandler("jar")
        ));
        project.setArtifacts(Set.of(depArtifact));
        return project;
    }

    private Set<String> readZipEntries(Path jarFile) throws IOException {
        try (ZipFile zip = new ZipFile(jarFile.toFile())) {
            return zip.stream().map(ZipEntry::getName).collect(Collectors.toSet());
        }
    }

    @Test
    void excludesMatchingFilesFromClassesAndDependencies() throws Exception {
        MavenProject project = prepareProject();
        PackagePluginMojo mojo = new PackagePluginMojo();
        setField(mojo, "project", project);
        setField(mojo, "archiverManager", new ServiceLoaderArchiverManager());
        setField(mojo, "excludes", List.of(" **/*.map ", "", "   "));

        mojo.execute();

        Path outputJar = tempDir.resolve("target/test-plugin-1.0.0.jar");
        assertEquals(outputJar.toFile(), project.getArtifact().getFile());

        Set<String> entries = readZipEntries(outputJar);
        assertTrue(entries.contains("luna-plugin.yaml"));
        assertTrue(entries.contains("frontend/App.js"));
        assertTrue(entries.contains("frontend/chunks/chunk.js"));
        assertTrue(entries.contains("ru/example/Plugin.class"));
        assertTrue(entries.contains("dep/Helper.class"));
        assertTrue(entries.contains("dep/lib.js"));

        assertFalse(entries.contains("root.map"));
        assertFalse(entries.contains("frontend/App.js.map"));
        assertFalse(entries.contains("frontend/chunks/chunk.js.map"));
        assertFalse(entries.contains("dep/lib.js.map"));
        assertFalse(entries.contains("META-INF/DUMMY.SF"));
    }

    @Test
    void includesMapFilesWhenExcludesNotConfigured() throws Exception {
        MavenProject project = prepareProject();
        PackagePluginMojo mojo = new PackagePluginMojo();
        setField(mojo, "project", project);
        setField(mojo, "archiverManager", new ServiceLoaderArchiverManager());

        mojo.execute();

        Path outputJar = tempDir.resolve("target/test-plugin-1.0.0.jar");
        Set<String> entries = readZipEntries(outputJar);
        assertTrue(entries.contains("root.map"));
        assertTrue(entries.contains("frontend/App.js.map"));
        assertTrue(entries.contains("frontend/chunks/chunk.js.map"));
        assertTrue(entries.contains("dep/lib.js.map"));
        assertTrue(entries.contains("frontend/App.js"));
        assertTrue(entries.contains("dep/Helper.class"));

        assertFalse(entries.contains("META-INF/DUMMY.SF"));
    }
}
