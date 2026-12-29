package ru.slie.luna.maven.mojo;

import jakarta.persistence.Entity;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import ru.slie.luna.ai.mcp.McpServerTarget;
import ru.slie.luna.maven.I18nResolver;
import ru.slie.luna.system.plugin.PluginDescriptor;
import ru.slie.luna.system.plugin.PluginResourceType;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.File;
import java.io.IOException;
import java.lang.annotation.Annotation;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static ru.slie.luna.maven.Constants.DESCRIPTOR_FILE;

@Mojo(name = "validate", defaultPhase = LifecyclePhase.PREPARE_PACKAGE, threadSafe = true, requiresDependencyResolution = ResolutionScope.COMPILE_PLUS_RUNTIME)
public class ValidatePluginDescriptorMojo extends AbstractMojo {
    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    @Parameter(defaultValue = "${project.build.directory}", readonly = true)
    private String buildDirectory;
    private final I18nResolver i18n = new I18nResolver();

    private ClassLoader projectClassLoader;

    private ClassLoader getProjectClassLoader() throws MojoExecutionException {
        if (projectClassLoader == null) {
            try {
                List<String> classpathElements = project.getCompileClasspathElements();
                URL[] urls = new URL[classpathElements.size()];

                for (int i = 0; i < classpathElements.size(); i++) {
                    urls[i] = new File(classpathElements.get(i)).toURI().toURL();
                }

                projectClassLoader = new URLClassLoader(urls, getClass().getClassLoader());
            } catch (Exception e) {
                throw new MojoExecutionException("Не удалось инициализировать ClassLoader проекта", e);
            }
        }
        return projectClassLoader;
    }

    void setProject(MavenProject project) {
        this.project = project;
    }

    private void validateInterface(String componentKey, String className, Class<?> targetInterface) throws MojoExecutionException {
        validateInterfaceAny(componentKey, className, targetInterface);
    }

    private void validateInterfaceAny(String componentKey, String className, Class<?>... allowedInterfaces) throws MojoExecutionException {
        try {
            ClassLoader loader = getProjectClassLoader();
            Class<?> componentClass = loader.loadClass(className);

            for (Class<?> targetInterface : allowedInterfaces) {
                if (targetInterface.isAssignableFrom(componentClass)) {
                    return;
                }
            }
            String expected = Arrays.stream(allowedInterfaces)
                    .map(Class::getCanonicalName)
                    .collect(java.util.stream.Collectors.joining(" | "));
            throw new MojoExecutionException(i18n.t("luna.descriptor.error.class_must_implemented", className, expected));
        } catch (ClassNotFoundException e) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.component.class_not_found", className, componentKey), e);
        }
    }

    private void validateAnnotation(String componentKey, String className, Class<? extends Annotation> annotationClass) throws MojoExecutionException {
        try {
            ClassLoader loader = getProjectClassLoader();
            Class<?> componentClass = loader.loadClass(className);

            if (!componentClass.isAnnotationPresent(annotationClass)) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.error.annotation_missing",
                        className, annotationClass.getCanonicalName()));
            }
        } catch (ClassNotFoundException e) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.component.class_not_found", className, componentKey), e);
        }
    }

    private void validateI18NResource(PluginDescriptor.Resource resource) throws MojoExecutionException {
        Path path = Path.of(project.getBuild().getOutputDirectory(), resource.getPath() + ".properties");
        if (!Files.isRegularFile(path)) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.resource.not_exists", resource.getPath() + ".properties"));
        }
    }

    private void validateStaticResource(PluginDescriptor.Resource resource) throws MojoExecutionException {
        Path path = Path.of(project.getBuild().getOutputDirectory(), resource.getPath());
        if (!Files.isRegularFile(path)) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.resource.not_exists", resource.getPath()));
        }
    }

    private static final Set<String> NAMED_VALUE_PARAM_ANNOTATIONS = Set.of(
            "Lorg/springframework/web/bind/annotation/PathVariable;",
            "Lorg/springframework/web/bind/annotation/RequestParam;",
            "Lorg/springframework/web/bind/annotation/RequestHeader;",
            "Lorg/springframework/web/bind/annotation/CookieValue;",
            "Lorg/springframework/web/bind/annotation/MatrixVariable;"
    );

    private void validateRest(PluginDescriptor.RestComp rest) throws MojoExecutionException {
        if (rest.getName() == null || rest.getName().trim().isEmpty()) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.rest.name_is_undefined"));
        }


        if (rest.getPackages() == null || rest.getPackages().isEmpty()) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.rest.package_is_undefined", rest.getName()));
        }

        for (String packName: rest.getPackages()) {
            Path packagePath = Path.of(project.getBuild().getOutputDirectory(), packName.replace(".", "/"));
            if (!Files.isDirectory(packagePath)) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.rest.package_not_found", packName, packagePath));
            }
            validateRestParameterNames(packagePath);
        }
    }

    private void validateRestParameterNames(Path packagePath) throws MojoExecutionException {
        List<String> missingMethods = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(packagePath)) {
            List<Path> classFiles = paths
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".class"))
                    .sorted()
                    .toList();

            for (Path classFile : classFiles) {
                validateClassParameterNames(classFile, missingMethods);
            }
        } catch (IOException e) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.error.failed_to_analyze_file", packagePath), e);
        }

        if (!missingMethods.isEmpty()) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.rest.missing_parameter_names", String.join(", ", missingMethods)));
        }
    }

    private void validateClassParameterNames(Path classFile, List<String> missingMethods) throws MojoExecutionException {
        try {
            ClassReader reader = new ClassReader(Files.readAllBytes(classFile));
            reader.accept(new ClassVisitor(Opcodes.ASM9) {
                private String className;

                @Override
                public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
                    this.className = name.replace('/', '.');
                }

                @Override
                public MethodVisitor visitMethod(int access, String methodName, String descriptor, String signature, String[] exceptions) {
                    if ((access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0) {
                        return null;
                    }
                    return new MethodVisitor(Opcodes.ASM9) {
                        private int paramIndex = 0;
                        private final Set<Integer> namedParamIndexes = new HashSet<>();
                        private final Set<Integer> unnamedSpringParams = new HashSet<>();

                        @Override
                        public void visitParameter(String paramName, int paramAccess) {
                            if (paramName != null && !paramName.isBlank()) {
                                namedParamIndexes.add(paramIndex);
                            }
                            paramIndex++;
                        }

                        @Override
                        public AnnotationVisitor visitParameterAnnotation(int parameter, String annDesc, boolean visible) {
                            if (!NAMED_VALUE_PARAM_ANNOTATIONS.contains(annDesc)) {
                                return null;
                            }
                            return new AnnotationVisitor(Opcodes.ASM9) {
                                private boolean hasExplicitName = false;

                                @Override
                                public void visit(String attrName, Object value) {
                                    if (("value".equals(attrName) || "name".equals(attrName))
                                            && value instanceof String s && !s.isBlank()) {
                                        hasExplicitName = true;
                                    }
                                }

                                @Override
                                public void visitEnd() {
                                    if (!hasExplicitName) {
                                        unnamedSpringParams.add(parameter);
                                    }
                                }
                            };
                        }

                        @Override
                        public void visitEnd() {
                            for (int parameter : unnamedSpringParams) {
                                if (!namedParamIndexes.contains(parameter)) {
                                    missingMethods.add(className + "#" + methodName);
                                    break;
                                }
                            }
                        }
                    };
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES);
        } catch (IOException e) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.error.failed_to_analyze_file", classFile), e);
        }
    }

    private void validateResources(Collection<PluginDescriptor.Resource> resources, Set<String> definedResourcesKey) throws MojoExecutionException {
        if (resources == null) {
            return;
        }

        for (PluginDescriptor.Resource resource: resources) {
            if (resource.getKey() == null) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.resource.property_required", "key"));
            }

            if (definedResourcesKey.contains(resource.getKey())) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.resource.duplicate.error", resource.getKey()));
            }

            definedResourcesKey.add(resource.getKey());

            if (resource.getPath() == null) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.resource.property_required", "path"));
            }

            if (resource.getType() == null) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.resource.property_required", "type"));
            }

            if (Objects.requireNonNull(resource.getType()) == PluginResourceType.I18N) {
                validateI18NResource(resource);
            } else {
                validateStaticResource(resource);
            }
        }
    }

    private void validateRoutes(Collection<PluginDescriptor.WebRouteComp> routes, Set<String> existsRouteNames) throws MojoExecutionException {
        if (routes == null) {
            return;
        }

        for (PluginDescriptor.WebRouteComp route: routes) {
            if (route.getRouteName() == null) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.route.property_required", "routeName"));
            }

            if (existsRouteNames.contains(route.getRouteName())) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.route.duplicate_error", route.getRouteName()));
            }

            if (route.getRoutePath() == null){
                throw new MojoExecutionException(i18n.t("luna.descriptor.route.property_required", "routePath"));
            }

            if (route.getComponent() == null){
                throw new MojoExecutionException(i18n.t("luna.descriptor.route.property_required", "component"));
            }

            Path path = Path.of(project.getBuild().getOutputDirectory(), route.getComponent());
            if (!Files.isRegularFile(path)) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.route.component_not_exists", route.getComponent()));
            }

            existsRouteNames.add(route.getRouteName());
            validateRoutes(route.getChildren(), existsRouteNames);
        }
    }

    private void validateComponent(PluginDescriptor.Component component, Set<String> existsComponentKeys, Set<String> resourceKeys, Class<?>... allowedInterfaces) throws MojoExecutionException {
        if (component.getKey() == null || component.getKey().trim().isEmpty()) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.component.property_required", "key"));
        }
        if (component.getName() == null || component.getName().trim().isEmpty()) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.component.property_required", "name"));
        }
        if (component.getClassName() == null || component.getClassName().trim().isEmpty()) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.component.property_required", "className"));
        }

        if (existsComponentKeys.contains(component.getKey())) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.component.duplicate.error", component.getKey()));
        }

        String classPath = component.getClassName().replace('.', File.separatorChar) + ".class";
        getLog().info(project.getBuild().getOutputDirectory());
        File classFile = new File(project.getBuild().getOutputDirectory(), classPath);

        if (allowedInterfaces != null && allowedInterfaces.length > 0) {
            validateInterfaceAny(component.getKey(), component.getClassName(), allowedInterfaces);
        } else if (!classFile.exists()) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.component.class_not_found", component.getClassName(), component.getKey()));
        }
        existsComponentKeys.add(component.getKey());
        validateResources(component.getResources(), resourceKeys);
    }

    private static final Pattern WEB_COMPONENT_NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9_-]*$");
    private static final Pattern ROUTE_PREFIX_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$");

    /**
     * Validates a web component reference: exactly one of {@code path} (an ES module built into the plugin)
     * or {@code name} (a component registered on the host, e.g. FieldContextOptions) must be set.
     *
     * @param property descriptor property the reference belongs to, used in error messages
     */
    private void validateWebComponent(PluginDescriptor.WebComponent webComponent, String owner, String property) throws MojoExecutionException {
        if (webComponent == null) {
            return;
        }

        String location = owner + "." + property;
        boolean hasPath = webComponent.getPath() != null && !webComponent.getPath().isBlank();
        boolean hasName = webComponent.getName() != null && !webComponent.getName().isBlank();

        if (!hasPath && !hasName) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.web_component.path_or_name_required", location));
        }
        if (hasPath && hasName) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.web_component.path_and_name", location));
        }

        if (hasPath) {
            String relativePath = webComponent.getPath().trim();
            if (!relativePath.endsWith(".js") && !relativePath.endsWith(".mjs")) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.web_component.not_js_module", relativePath, location));
            }
            Path path = Path.of(project.getBuild().getOutputDirectory(), relativePath.replaceFirst("^/", ""));
            if (!Files.isRegularFile(path)) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.route.file_not_exists", relativePath));
            }
        } else if (!WEB_COMPONENT_NAME.matcher(webComponent.getName().trim()).matches()) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.web_component.invalid_name", webComponent.getName(), location));
        }
    }

    private void validateWizardSteps(List<PluginDescriptor.WizardStepComp> wizardSteps, String providerKey) throws MojoExecutionException {
        if (wizardSteps == null) {
            return;
        }
        Set<String> stepKeys = new HashSet<>();
        for (PluginDescriptor.WizardStepComp step : wizardSteps) {
            if (step == null || step.getKey() == null || step.getKey().isBlank()) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.wizard_step.property_required",
                        providerKey + ".wizardSteps[].key"));
            }
            String stepKey = step.getKey().trim();
            if (!stepKeys.add(stepKey)) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.wizard_step.duplicate_error",
                        stepKey, providerKey));
            }
            if (step.getTitle() == null || step.getTitle().isEmpty()) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.wizard_step.property_required",
                        providerKey + ".wizardSteps[" + stepKey + "].title"));
            }
            if (step.getComponent() == null) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.wizard_step.property_required",
                        providerKey + ".wizardSteps[" + stepKey + "].component"));
            }
            validateWebComponent(step.getComponent(), providerKey, "wizardSteps[" + stepKey + "].component");
            if (step.getPlacement() != null && !step.getPlacement().isBlank()) {
                String placement = step.getPlacement().trim();
                if (!"after_details".equalsIgnoreCase(placement) && !"after_members".equalsIgnoreCase(placement)) {
                    throw new MojoExecutionException(i18n.t("luna.descriptor.wizard_step.invalid_placement",
                            step.getPlacement(), stepKey));
                }
            }
        }
    }

    private void validateWebComponents(List<PluginDescriptor.WebComponent> webComponents, String owner, String property) throws MojoExecutionException {
        if (webComponents == null) {
            return;
        }
        for (PluginDescriptor.WebComponent webComponent: webComponents) {
            if (webComponent == null) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.web_component.path_or_name_required", owner + "." + property));
            }
            validateWebComponent(webComponent, owner, property);
        }
    }

    private void validateComponents(Collection<? extends PluginDescriptor.Component> components, Set<String> existsComponentKeys, Set<String> resourceKeys, Class<?>... allowedInterfaces) throws MojoExecutionException {
        if (components != null) {
            for (PluginDescriptor.Component component: components) {
                validateComponent(component, existsComponentKeys, resourceKeys, allowedInterfaces);
            }
        }
    }

    private void validateProjectTemplates(List<String> projectTemplates) throws MojoExecutionException {
        if (projectTemplates == null) {
            return;
        }
        for (String templatePath : projectTemplates) {
            if (templatePath == null || templatePath.isBlank()) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.resource.property_required", "projectTemplates[]"));
            }
            Path path = Path.of(project.getBuild().getOutputDirectory(), templatePath.trim().replaceFirst("^/", ""));
            if (!Files.isRegularFile(path)) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.resource.not_exists", templatePath));
            }
        }
    }

    private void validateAiGuides(List<PluginDescriptor.AiGuideComp> aiGuides) throws MojoExecutionException {
        if (aiGuides == null) {
            return;
        }
        Set<String> guideKeys = new HashSet<>();
        for (PluginDescriptor.AiGuideComp guide : aiGuides) {
            if (guide == null || guide.getKey() == null || guide.getKey().isBlank()) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.ai_guide.property_required", "key"));
            }
            String key = guide.getKey().trim();
            if (!guideKeys.add(key)) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.ai_guide.duplicate_error", key));
            }
            if (guide.getTitle() == null || guide.getTitle().isBlank()) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.ai_guide.property_required", key + ".title"));
            }
            if (guide.getWhenToUse() == null || guide.getWhenToUse().isBlank()) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.ai_guide.property_required", key + ".whenToUse"));
            }
            if (guide.getPath() == null || guide.getPath().isBlank()) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.ai_guide.property_required", key + ".path"));
            }
            if (guide.getTarget() != null && !guide.getTarget().isBlank()) {
                try {
                    McpServerTarget.fromValue(guide.getTarget());
                } catch (IllegalArgumentException e) {
                    throw new MojoExecutionException(i18n.t("luna.descriptor.ai_guide.invalid_target", guide.getTarget(), key), e);
                }
            }
            Path path = Path.of(project.getBuild().getOutputDirectory(), guide.getPath().trim().replaceFirst("^/", ""));
            if (!Files.isRegularFile(path)) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.resource.not_exists", guide.getPath()));
            }
        }
    }

    private void validateWorkflowFunctions(List<PluginDescriptor.WorkflowFunctionComp> functions, Set<String> existsComponentKeys, Set<String> resourceKeys, Class<?> requiredImpl) throws MojoExecutionException {
        if (functions == null || functions.isEmpty()) {
            return;
        }

        for (PluginDescriptor.WorkflowFunctionComp workflowFunction: functions) {
            validateComponent(workflowFunction, existsComponentKeys, resourceKeys, requiredImpl);

            validateWebComponent(workflowFunction.getViewComponent(), workflowFunction.getKey(), "viewComponent");
            validateWebComponent(workflowFunction.getFormComponent(), workflowFunction.getKey(), "formComponent");
        }
    }

    @Override
    public void execute() throws MojoExecutionException {
        Path descriptorPath = Paths.get(project.getBuild().getOutputDirectory(), DESCRIPTOR_FILE);
        PluginDescriptor descriptor = new YAMLMapper().readValue(descriptorPath, PluginDescriptor.class);

        if (descriptor.getKey() == null || descriptor.getKey().trim().isEmpty()) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.key_required"));
        }

        if (descriptor.getRoutePrefix() != null && !descriptor.getRoutePrefix().isBlank()
                && !ROUTE_PREFIX_PATTERN.matcher(descriptor.getRoutePrefix().trim()).matches()) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.route_prefix_invalid", descriptor.getRoutePrefix()));
        }

        if (descriptor.getName() == null || descriptor.getName().trim().isEmpty()) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.name_required"));
        }

        if (descriptor.getVersion() == null || descriptor.getVersion().trim().isEmpty()) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.version_required"));
        }

        if (descriptor.getVendor() == null) {
            throw new MojoExecutionException(i18n.t("luna.descriptor.vendor_required"));
        } else {
            if (descriptor.getVendor().getName() == null || descriptor.getVendor().getName().trim().isEmpty()) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.vendor_name_required"));
            }

            if (descriptor.getVendor().getUrl() == null || descriptor.getVendor().getUrl().trim().isEmpty()) {
                throw new MojoExecutionException(i18n.t("luna.descriptor.vendor_url_required"));
            }
        }

        Set<String> componentKeys = new HashSet<>();
        Set<String> resourceKeys = new HashSet<>();
        validateComponents(descriptor.getComponents(), componentKeys, resourceKeys);
        validateComponents(descriptor.getFilters(), componentKeys, resourceKeys);
        validateComponents(descriptor.getQueryFunctions(), componentKeys, resourceKeys, ru.slie.luna.issue.query.func.QueryFunction.class);
        validateComponents(descriptor.getClauseValueProviders(), componentKeys, resourceKeys, ru.slie.luna.issue.query.value.ClauseValueProvider.class);
        validateComponents(descriptor.getWebSections(), componentKeys, resourceKeys, ru.slie.luna.web.WebSection.class);
        validateComponents(descriptor.getWebSectionProviders(), componentKeys, resourceKeys, ru.slie.luna.web.WebSectionProvider.class);
        validateComponents(descriptor.getWebItems(), componentKeys, resourceKeys, ru.slie.luna.web.WebItem.class);
        validateComponents(descriptor.getWebItemProviders(), componentKeys, resourceKeys, ru.slie.luna.web.WebItemProvider.class);

        validateWorkflowFunctions(descriptor.getWorkflowConditions(), componentKeys, resourceKeys, ru.slie.luna.issue.workflow.condition.WorkflowCondition.class);
        validateWorkflowFunctions(descriptor.getWorkflowValidators(), componentKeys, resourceKeys, ru.slie.luna.issue.workflow.validator.WorkflowValidator.class);
        validateWorkflowFunctions(descriptor.getWorkflowPostfunctions(), componentKeys, resourceKeys, ru.slie.luna.issue.workflow.postfunction.WorkflowPostfunction.class);

        if (descriptor.getFieldTypes() != null) {
            for (PluginDescriptor.FieldTypeComp customFieldType: descriptor.getFieldTypes()) {
                validateComponent(customFieldType, componentKeys, resourceKeys, ru.slie.luna.issue.field.type.FieldType.class);

                String owner = customFieldType.getKey();
                validateWebComponents(customFieldType.getViewComponents(), owner, "viewComponents");
                validateWebComponents(customFieldType.getFormComponents(), owner, "formComponents");
                validateWebComponents(customFieldType.getNavigatorComponents(), owner, "navigatorComponents");
                validateWebComponent(customFieldType.getOptionsComponent(), owner, "optionsComponent");
                validateWebComponent(customFieldType.getPreviewComponent(), owner, "previewComponent");
            }
        }

        if (descriptor.getWebPanels() != null) {
            for (PluginDescriptor.WebPanelComp component : descriptor.getWebPanels()) {
                validateComponent(component, componentKeys, resourceKeys, ru.slie.luna.web.WebPanel.class);
                validateWebComponent(component.getWebComponent(), component.getKey(), "webComponent");
            }
        }

        if (descriptor.getFieldSearchers() != null) {
            for (PluginDescriptor.FieldSearcherComp customFieldSearcher: descriptor.getFieldSearchers()) {
                validateComponent(customFieldSearcher, componentKeys, resourceKeys, ru.slie.luna.issue.field.searcher.FieldSearcher.class);
                validateWebComponent(customFieldSearcher.getFormComponent(), customFieldSearcher.getKey(), "formComponent");
            }
        }

        if (descriptor.getIssuesExportModules() != null) {
            for (PluginDescriptor.IssuesExportModuleComp exportModule: descriptor.getIssuesExportModules()) {
                validateComponent(exportModule, componentKeys, resourceKeys, ru.slie.luna.issue.export.IssuesExportModule.class);
                validateWebComponent(exportModule.getWebComponent(), exportModule.getKey(), "webComponent");
            }
        }

        if (descriptor.getReportModules() != null) {
            for (PluginDescriptor.ReportModuleComp reportModule: descriptor.getReportModules()) {
                validateComponent(reportModule, componentKeys, resourceKeys, ru.slie.luna.report.ReportModule.class);
                validateWebComponent(reportModule.getWebComponent(), reportModule.getKey(), "webComponent");
                validateWebComponent(reportModule.getPreviewComponent(), reportModule.getKey(), "previewComponent");
            }
        }

        if (descriptor.getDashboardWidgets() != null) {
            for (PluginDescriptor.DashboardWidgetComp widget: descriptor.getDashboardWidgets()) {
                validateComponent(widget, componentKeys, resourceKeys, ru.slie.luna.dashboard.DashboardWidgetType.class);
                if (widget.getViewComponent() == null) {
                    throw new MojoExecutionException(i18n.t("luna.descriptor.component.property_required", widget.getKey() + ".viewComponent"));
                }
                validateWebComponent(widget.getViewComponent(), widget.getKey(), "viewComponent");
                validateWebComponent(widget.getFormComponent(), widget.getKey(), "formComponent");
                validateWebComponent(widget.getPreviewComponent(), widget.getKey(), "previewComponent");
            }
        }

        if (descriptor.getDirectoryTypes() != null) {
            for (PluginDescriptor.DirectoryTypeComp directoryType: descriptor.getDirectoryTypes()) {
                validateComponent(directoryType, componentKeys, resourceKeys, ru.slie.luna.directory.DirectoryType.class);
                validateWebComponent(directoryType.getWebComponent(), directoryType.getKey(), "webComponent");
            }
        }

        if (descriptor.getBulkActions() != null) {
            for (PluginDescriptor.BulkActionComp bulkAction: descriptor.getBulkActions()) {
                validateComponent(bulkAction, componentKeys, resourceKeys, ru.slie.luna.issue.bulk.BulkAction.class);
                validateWebComponent(bulkAction.getParamsComponent(), bulkAction.getKey(), "paramsComponent");
                validateWebComponent(bulkAction.getConfirmComponent(), bulkAction.getKey(), "confirmComponent");
            }
        }

        validateComponents(descriptor.getProjectImportParticipants(), componentKeys, resourceKeys, ru.slie.luna.system.restore.project.ProjectImportParticipant.class);
        validateComponents(descriptor.getProjectCopyParticipants(), componentKeys, resourceKeys, ru.slie.luna.project.template.ProjectCopyParticipant.class);
        validateComponents(descriptor.getSampleDataParticipants(), componentKeys, resourceKeys, ru.slie.luna.project.template.SampleDataParticipant.class);
        validateComponents(descriptor.getDashboardVariableProviders(), componentKeys, resourceKeys,
                ru.slie.luna.dashboard.variable.DashboardVariableProvider.class,
                ru.slie.luna.dashboard.variable.DashboardVariableType.class);
        validateComponents(descriptor.getUserAttributeProviders(), componentKeys, resourceKeys, ru.slie.luna.user.attribute.UserAttributeProvider.class);
        validateComponents(descriptor.getNotificationTypeProviders(), componentKeys, resourceKeys, ru.slie.luna.notification.NotificationTypeProvider.class);
        validateComponents(descriptor.getNotificationChannelProviders(), componentKeys, resourceKeys, ru.slie.luna.notification.channel.NotificationChannelProvider.class);
        validateComponents(descriptor.getMcpToolProviders(), componentKeys, resourceKeys);

        if (descriptor.getWorklogExtensions() != null) {
            for (PluginDescriptor.WorklogExtensionComp ext : descriptor.getWorklogExtensions()) {
                validateComponent(ext, componentKeys, resourceKeys, ru.slie.luna.issue.worklog.WorklogExtension.class);
                validateWebComponent(ext.getFormComponent(), ext.getKey(), "formComponent");
                validateWebComponent(ext.getItemComponent(), ext.getKey(), "itemComponent");
            }
        }

        if (descriptor.getProjectImporters() != null) {
            for (PluginDescriptor.ProjectImporterComp importer : descriptor.getProjectImporters()) {
                validateComponent(importer, componentKeys, resourceKeys, ru.slie.luna.imports.ProjectImportProvider.class);
                validateWebComponent(importer.getSourceComponent(), importer.getKey(), "sourceComponent");
                validateWebComponent(importer.getReviewComponent(), importer.getKey(), "reviewComponent");
            }
        }

        if (descriptor.getProjectTemplateProviders() != null) {
            for (PluginDescriptor.ProjectTemplateProviderComp provider : descriptor.getProjectTemplateProviders()) {
                validateComponent(provider, componentKeys, resourceKeys, ru.slie.luna.project.template.ProjectTemplateProvider.class);
                validateWizardSteps(provider.getWizardSteps(), provider.getKey());
                validateWebComponent(provider.getPreviewComponent(), provider.getKey(), "previewComponent");
            }
        }

        validateProjectTemplates(descriptor.getProjectTemplates());
        validateAiGuides(descriptor.getAiGuides());

        validateRoutes(descriptor.getRoutes(), new HashSet<>());
        validateResources(descriptor.getResources(), resourceKeys);

        if (descriptor.getScanPackages() != null) {
            for (String pack: descriptor.getScanPackages()) {
                Path packagePath = Path.of(project.getBuild().getOutputDirectory(), pack.replace(".", "/"));
                if (!Files.isDirectory(packagePath)) {
                    throw new MojoExecutionException(i18n.t("luna.descriptor.scan.package_not_found", pack, packagePath));
                }
            }
        }

        if (descriptor.getActiveDocs() != null) {
            for (String activeDocClass: descriptor.getActiveDocs()) {
                String classPath = activeDocClass.replace('.', File.separatorChar) + ".class";
                File classFile = new File(project.getBuild().getOutputDirectory(), classPath);
                if (!classFile.exists()) {
                    throw new MojoExecutionException(i18n.t("luna.descriptor.active_docs.class_not_found", activeDocClass));
                }

                validateInterface("activeDocs", activeDocClass, ru.slie.luna.regolith.ActiveDocEntity.class);
                validateAnnotation("activeDocs", activeDocClass, Entity.class);
            }
        }

        if (descriptor.getRestPackages() != null) {
            for (PluginDescriptor.RestComp rest: descriptor.getRestPackages()) {
                validateRest(rest);
            }
        }
    }
}
