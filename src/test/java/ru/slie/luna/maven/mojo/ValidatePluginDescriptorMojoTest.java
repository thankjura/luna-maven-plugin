package ru.slie.luna.maven.mojo;

import org.apache.maven.model.Build;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.slie.luna.dashboard.variable.DashboardVariableProvider;
import ru.slie.luna.imports.ProjectImportProvider;
import ru.slie.luna.issue.worklog.WorklogExtension;
import ru.slie.luna.notification.NotificationTypeProvider;
import ru.slie.luna.notification.channel.NotificationChannelProvider;
import ru.slie.luna.project.template.ProjectCopyParticipant;
import ru.slie.luna.project.template.ProjectTemplateProvider;
import ru.slie.luna.project.template.SampleDataParticipant;
import ru.slie.luna.user.attribute.UserAttributeProvider;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ValidatePluginDescriptorMojoTest {
    @TempDir
    Path tempDir;

    private Path classesDir;
    private ValidatePluginDescriptorMojo mojo;

    @BeforeEach
    void setUp() throws IOException {
        classesDir = Files.createDirectories(tempDir.resolve("classes"));
        Files.createDirectories(classesDir.resolve("frontend"));
        Files.writeString(classesDir.resolve("frontend/Form.js"), "export default {};");
        Files.writeString(classesDir.resolve("frontend/Item.js"), "export default {};");
        Files.writeString(classesDir.resolve("frontend/Source.js"), "export default {};");
        Files.writeString(classesDir.resolve("frontend/Review.js"), "export default {};");
        Files.writeString(classesDir.resolve("frontend/Preview.js"), "export default {};");
        Files.createDirectories(classesDir.resolve("ai"));
        Files.writeString(classesDir.resolve("ai/guide.md"), "# Guide\n");
        Files.createDirectories(classesDir.resolve("templates"));
        Files.writeString(classesDir.resolve("templates/demo.yaml"), "key: demo\n");

        compileStubs();

        MavenProject project = new MavenProject() {
            @Override
            public List<String> getCompileClasspathElements() {
                return List.of(classesDir.toString());
            }
        };
        Build build = new Build();
        build.setOutputDirectory(classesDir.toString());
        project.setBuild(build);

        mojo = new ValidatePluginDescriptorMojo();
        mojo.setProject(project);
    }

    private void compileStubs() throws IOException {
        Path srcDir = Files.createDirectories(tempDir.resolve("src/testpkg"));
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        writeStub(srcDir, "PlainComp", "public class PlainComp {}");
        writeStub(srcDir, "WorklogExt", "public abstract class WorklogExt implements " + WorklogExtension.class.getCanonicalName() + " {}");
        writeStub(srcDir, "Importer", "public abstract class Importer implements " + ProjectImportProvider.class.getCanonicalName() + " {}");
        writeStub(srcDir, "TemplateProv", "public abstract class TemplateProv implements " + ProjectTemplateProvider.class.getCanonicalName() + " {}");
        writeStub(srcDir, "CopyPart", "public abstract class CopyPart implements " + ProjectCopyParticipant.class.getCanonicalName() + " {}");
        writeStub(srcDir, "SamplePart", "public abstract class SamplePart implements " + SampleDataParticipant.class.getCanonicalName() + " {}");
        writeStub(srcDir, "DashVarProv", "public abstract class DashVarProv implements " + DashboardVariableProvider.class.getCanonicalName() + " {}");
        writeStub(srcDir, "UserAttrProv", "public abstract class UserAttrProv implements " + UserAttributeProvider.class.getCanonicalName() + " {}");
        writeStub(srcDir, "NotifTypeProv", "public abstract class NotifTypeProv implements " + NotificationTypeProvider.class.getCanonicalName() + " {}");
        writeStub(srcDir, "NotifChannelProv", "public abstract class NotifChannelProv implements " + NotificationChannelProvider.class.getCanonicalName() + " {}");
        List<String> args = List.of(
                "-d", classesDir.toString(),
                srcDir.resolve("PlainComp.java").toString(),
                srcDir.resolve("WorklogExt.java").toString(),
                srcDir.resolve("Importer.java").toString(),
                srcDir.resolve("TemplateProv.java").toString(),
                srcDir.resolve("CopyPart.java").toString(),
                srcDir.resolve("SamplePart.java").toString(),
                srcDir.resolve("DashVarProv.java").toString(),
                srcDir.resolve("UserAttrProv.java").toString(),
                srcDir.resolve("NotifTypeProv.java").toString(),
                srcDir.resolve("NotifChannelProv.java").toString()
        );
        int exit = compiler.run(null, null, null, args.toArray(String[]::new));
        assertTrue(exit == 0, "Failed to compile stub classes");
    }

    private static void writeStub(Path dir, String name, String declaration) throws IOException {
        Files.writeString(dir.resolve(name + ".java"), "package testpkg;\n" + declaration + "\n", StandardCharsets.UTF_8);
    }

    private void writeDescriptor(String yaml) throws IOException {
        Files.writeString(classesDir.resolve("luna-plugin.yaml"), yaml, StandardCharsets.UTF_8);
    }

    @Test
    void acceptsLocalizedDescriptorWithAllExtendedSections() throws IOException {
        writeDescriptor("""
                key: ru.example.full
                name:
                  en: Full Plugin
                  ru: Полный плагин
                description:
                  en: English description
                  ru: Русское описание
                version: 1.0.0
                vendor:
                  name: Example
                  url: https://example.com
                projectTemplates:
                  - templates/demo.yaml
                worklogExtensions:
                  - key: wlExt
                    name:
                      en: Worklog extension
                      ru: Расширение трудозатрат
                    description:
                      en: Adds billing field
                      ru: Добавляет поле биллинга
                    className: testpkg.WorklogExt
                    formComponent:
                      path: frontend/Form.js
                    itemComponent:
                      path: frontend/Item.js
                projectImporters:
                  - key: importer
                    name:
                      en: Importer
                      ru: Импортёр
                    className: testpkg.Importer
                    sourceComponent:
                      path: frontend/Source.js
                    reviewComponent:
                      path: frontend/Review.js
                projectTemplateProviders:
                  - key: tplProv
                    name:
                      en: Templates
                      ru: Шаблоны
                    className: testpkg.TemplateProv
                    wizardSteps:
                      - key: extra
                        title:
                          en: Extra settings
                          ru: Доп. настройки
                        placement: after_members
                        component:
                          path: frontend/Form.js
                    previewComponent:
                      path: frontend/Preview.js
                projectCopyParticipants:
                  - key: copyPart
                    name:
                      en: Copy
                      ru: Копирование
                    className: testpkg.CopyPart
                sampleDataParticipants:
                  - key: samplePart
                    name:
                      en: Sample
                      ru: Тестовые данные
                    className: testpkg.SamplePart
                dashboardVariableProviders:
                  - key: dashVar
                    name:
                      en: Dashboard variables
                      ru: Переменные дашборда
                    className: testpkg.DashVarProv
                userAttributeProviders:
                  - key: userAttr
                    name:
                      en: User attributes
                      ru: Атрибуты пользователя
                    className: testpkg.UserAttrProv
                notificationTypeProviders:
                  - key: notifTypes
                    name:
                      en: Notification types
                      ru: Типы уведомлений
                    className: testpkg.NotifTypeProv
                notificationChannelProviders:
                  - key: notifChannel
                    name:
                      en: Telegram channel
                      ru: Канал Telegram
                    className: testpkg.NotifChannelProv
                mcpToolProviders:
                  - key: mcpTools
                    name:
                      en: MCP tools
                      ru: MCP-инструменты
                    className: testpkg.PlainComp
                aiGuides:
                  - key: main
                    title: Main guide
                    whenToUse: When testing
                    path: ai/guide.md
                    target: work
                """);

        assertDoesNotThrow(() -> mojo.execute());
    }

    @Test
    void acceptsPlainScalarNameAndDescription() throws IOException {
        writeDescriptor("""
                key: ru.example.scalar
                name: Scalar Plugin
                description: Plain text
                version: 1.0.0
                vendor:
                  name: Example
                  url: https://example.com
                components:
                  - key: comp
                    name: Plain component
                    className: testpkg.PlainComp
                """);

        assertDoesNotThrow(() -> mojo.execute());
    }

    @Test
    void rejectsEmptyLocalizedComponentName() throws IOException {
        writeDescriptor("""
                key: ru.example.badname
                name: Valid Plugin
                version: 1.0.0
                vendor:
                  name: Example
                  url: https://example.com
                components:
                  - key: comp
                    name: {}
                    className: testpkg.PlainComp
                """);

        assertThrows(MojoExecutionException.class, () -> mojo.execute());
    }

    @Test
    void rejectsMissingAiGuideFileAndInvalidTargetAndDuplicateKey() throws IOException {
        writeDescriptor("""
                key: ru.example.guide1
                name: Guide Plugin
                version: 1.0.0
                vendor:
                  name: Example
                  url: https://example.com
                aiGuides:
                  - key: g1
                    title: Guide 1
                    whenToUse: Always
                    path: ai/missing.md
                """);
        assertThrows(MojoExecutionException.class, () -> mojo.execute());

        writeDescriptor("""
                key: ru.example.guide2
                name: Guide Plugin
                version: 1.0.0
                vendor:
                  name: Example
                  url: https://example.com
                aiGuides:
                  - key: g1
                    title: Guide 1
                    whenToUse: Always
                    path: ai/guide.md
                    target: invalid
                """);
        assertThrows(MojoExecutionException.class, () -> mojo.execute());

        writeDescriptor("""
                key: ru.example.guide3
                name: Guide Plugin
                version: 1.0.0
                vendor:
                  name: Example
                  url: https://example.com
                aiGuides:
                  - key: dup
                    title: Guide 1
                    whenToUse: Always
                    path: ai/guide.md
                  - key: dup
                    title: Guide 2
                    whenToUse: Always
                    path: ai/guide.md
                """);
        assertThrows(MojoExecutionException.class, () -> mojo.execute());
    }

    @Test
    void rejectsMissingProjectTemplateFile() throws IOException {
        writeDescriptor("""
                key: ru.example.tpl
                name: Template Plugin
                version: 1.0.0
                vendor:
                  name: Example
                  url: https://example.com
                projectTemplates:
                  - templates/missing.yaml
                """);

        assertThrows(MojoExecutionException.class, () -> mojo.execute());
    }

    @Test
    void rejectsWrongInterfaceAndMissingWebComponent() throws IOException {
        writeDescriptor("""
                key: ru.example.iface
                name: Interface Plugin
                version: 1.0.0
                vendor:
                  name: Example
                  url: https://example.com
                worklogExtensions:
                  - key: wl
                    name: Worklog
                    className: testpkg.PlainComp
                """);
        assertThrows(MojoExecutionException.class, () -> mojo.execute());

        writeDescriptor("""
                key: ru.example.webcomp
                name: WebComp Plugin
                version: 1.0.0
                vendor:
                  name: Example
                  url: https://example.com
                projectImporters:
                  - key: imp
                    name: Importer
                    className: testpkg.Importer
                    reviewComponent:
                      path: frontend/Missing.js
                """);
        assertThrows(MojoExecutionException.class, () -> mojo.execute());
    }

    @Test
    void rejectsInvalidWizardStepPlacementAndDuplicateKeys() throws IOException {
        writeDescriptor("""
                key: ru.example.wiz1
                name: Wizard Plugin
                version: 1.0.0
                vendor:
                  name: Example
                  url: https://example.com
                projectTemplateProviders:
                  - key: tplProv
                    name: Templates
                    className: testpkg.TemplateProv
                    wizardSteps:
                      - key: bad-place
                        title: Bad placement
                        placement: invalid_place
                        component:
                          path: frontend/Form.js
                """);
        assertThrows(MojoExecutionException.class, () -> mojo.execute());

        writeDescriptor("""
                key: ru.example.wiz2
                name: Wizard Plugin
                version: 1.0.0
                vendor:
                  name: Example
                  url: https://example.com
                projectTemplateProviders:
                  - key: tplProv
                    name: Templates
                    className: testpkg.TemplateProv
                    wizardSteps:
                      - key: dup
                        title: First
                        component:
                          path: frontend/Form.js
                      - key: dup
                        title: Second
                        component:
                          path: frontend/Preview.js
                """);
        assertThrows(MojoExecutionException.class, () -> mojo.execute());
    }

    @Test
    void rejectsNotificationProvidersWithWrongInterface() throws IOException {
        writeDescriptor("""
                key: ru.example.notif.bad
                name: Bad Notification Channel Plugin
                version: 1.0.0
                vendor:
                  name: Example
                  url: https://example.com
                notificationChannelProviders:
                  - key: badChannel
                    name: Bad channel
                    className: testpkg.PlainComp
                """);
        assertThrows(MojoExecutionException.class, () -> mojo.execute());

        writeDescriptor("""
                key: ru.example.notif.type.bad
                name: Bad Notification Type Plugin
                version: 1.0.0
                vendor:
                  name: Example
                  url: https://example.com
                notificationTypeProviders:
                  - key: badType
                    name: Bad type
                    className: testpkg.PlainComp
                """);
        assertThrows(MojoExecutionException.class, () -> mojo.execute());
    }
}
