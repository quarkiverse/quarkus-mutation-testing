package io.quarkiverse.mutationtesting.deployment;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import jakarta.inject.Singleton;

import org.eclipse.microprofile.config.ConfigProvider;
import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationTarget;
import org.jboss.jandex.AnnotationTransformation;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;

import io.quarkiverse.mutationtesting.runtime.Mutant;
import io.quarkiverse.mutationtesting.runtime.MutationReport;
import io.quarkiverse.mutationtesting.runtime.MutationRun;
import io.quarkiverse.mutationtesting.runtime.MutationTestingBuildTimeConfig;
import io.quarkiverse.mutationtesting.runtime.PitXmlReport;
import io.quarkiverse.mutationtesting.runtime.RequestTargetProbe;
import io.quarkiverse.mutationtesting.runtime.RunLimit;
import io.quarkiverse.mutationtesting.runtime.Switchability;
import io.quarkiverse.mutationtesting.runtime.SwitchableHttpPermissionPolicy;
import io.quarkiverse.mutationtesting.runtime.SwitchableInterceptorChain;
import io.quarkiverse.mutationtesting.runtime.SwitchableMethodBody;
import io.quarkiverse.mutationtesting.runtime.SwitchableMethodBodyInterceptor;
import io.quarkiverse.mutationtesting.runtime.SwitchableSecurityCheckStorage;
import io.quarkiverse.mutationtesting.runtime.SwitchableTransactionInnerInterceptor;
import io.quarkiverse.mutationtesting.runtime.SwitchableTransactionOuterInterceptor;
import io.quarkiverse.mutationtesting.runtime.SwitchableTransactional;
import io.quarkiverse.mutationtesting.runtime.SwitchableValidator;
import io.quarkiverse.mutationtesting.runtime.Thresholds;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.arc.deployment.AnnotationsTransformerBuildItem;
import io.quarkus.arc.deployment.BeanDiscoveryFinishedBuildItem;
import io.quarkus.arc.deployment.SyntheticBeanBuildItem;
import io.quarkus.arc.deployment.UnremovableBeanBuildItem;
import io.quarkus.arc.deployment.ValidationPhaseBuildItem;
import io.quarkus.arc.impl.InterceptedMethodMetadata;
import io.quarkus.arc.impl.InvocationContexts;
import io.quarkus.arc.processor.BeanInfo;
import io.quarkus.arc.processor.InterceptorInfo;
import io.quarkus.deployment.ApplicationArchive;
import io.quarkus.deployment.Capabilities;
import io.quarkus.deployment.Capability;
import io.quarkus.deployment.IsTest;
import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.ApplicationArchivesBuildItem;
import io.quarkus.deployment.builditem.BytecodeTransformerBuildItem;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.GeneratedResourceBuildItem;
import io.quarkus.deployment.pkg.builditem.OutputTargetBuildItem;
import io.quarkus.resteasy.reactive.spi.ContainerResponseFilterBuildItem;
import io.quarkus.runtime.configuration.ConfigurationException;
import io.quarkus.security.spi.ClassSecurityCheckStorageBuildItem;
import io.quarkus.security.spi.RegisterClassSecurityCheckBuildItem;
import io.quarkus.security.spi.runtime.SecurityCheck;
import io.smallrye.classfile.Annotation;
import io.smallrye.classfile.AnnotationElement;
import io.smallrye.classfile.Attributes;
import io.smallrye.classfile.ClassFile;
import io.smallrye.classfile.ClassModel;
import io.smallrye.classfile.ClassTransform;
import io.smallrye.classfile.CodeBuilder;
import io.smallrye.classfile.CodeElement;
import io.smallrye.classfile.CodeTransform;
import io.smallrye.classfile.Label;
import io.smallrye.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import io.smallrye.common.annotation.Identifier;

class MutationTestingProcessor {

    private static final String FEATURE = "mutation-testing";
    private static final ClassDesc MUTATION_RUN = ClassDesc.ofDescriptor(MutationRun.class.descriptorString());
    private static final ClassDesc SWITCHABLE_HTTP_PERMISSION_POLICY = ClassDesc
            .ofDescriptor(SwitchableHttpPermissionPolicy.class.descriptorString());
    private static final String ABSTRACT_PATH_MATCHING_POLICY = "io.quarkus.vertx.http.runtime.security.AbstractPathMatchingHttpSecurityPolicy";
    private static final String CHECK_PERMISSION_DESCRIPTOR = "(Lio/vertx/ext/web/RoutingContext;"
            + "Lio/smallrye/mutiny/Uni;"
            + "Lio/quarkus/vertx/http/runtime/security/HttpSecurityPolicy$AuthorizationRequestContext;)"
            + "Lio/smallrye/mutiny/Uni;";
    private static final MethodTypeDesc CHECK_PERMISSION_HOOK = MethodTypeDesc.ofDescriptor(
            "(Ljava/lang/Object;Lio/vertx/ext/web/RoutingContext;Lio/smallrye/mutiny/Uni;"
                    + "Lio/quarkus/vertx/http/runtime/security/HttpSecurityPolicy$AuthorizationRequestContext;)"
                    + "Lio/smallrye/mutiny/Uni;");
    private static final ClassDesc INTERCEPTED_METHOD_METADATA = ClassDesc
            .ofDescriptor(InterceptedMethodMetadata.class.descriptorString());
    private static final ClassDesc SWITCHABLE_INTERCEPTOR_CHAIN = ClassDesc
            .ofDescriptor(SwitchableInterceptorChain.class.descriptorString());
    private static final MethodTypeDesc PERFORM_AROUND_INVOKE = MethodTypeDesc.of(
            ClassDesc.ofDescriptor(Object.class.descriptorString()),
            ClassDesc.ofDescriptor(Object.class.descriptorString()),
            ClassDesc.ofDescriptor(Object[].class.descriptorString()),
            INTERCEPTED_METHOD_METADATA);
    private static final MethodTypeDesc INTERCEPTOR_CHAIN_FILTER = MethodTypeDesc.of(
            INTERCEPTED_METHOD_METADATA,
            INTERCEPTED_METHOD_METADATA);

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem(FEATURE);
    }

    @BuildStep(onlyIf = IsTest.class)
    void reportRequestTargetsToTestTracing(Capabilities capabilities,
            BuildProducer<ContainerResponseFilterBuildItem> responseFilters) {
        if (capabilities.isPresent(Capability.REST)) {
            responseFilters.produce(new ContainerResponseFilterBuildItem.Builder(RequestTargetProbe.class.getName()).build());
        }
    }

    @BuildStep(onlyIf = IsTest.class)
    void makeSecurityChecksSwitchable(Capabilities capabilities,
            BuildProducer<AdditionalBeanBuildItem> additionalBeans,
            BuildProducer<BytecodeTransformerBuildItem> bytecodeTransformers) {
        if (capabilities.isPresent(Capability.SECURITY)) {
            additionalBeans.produce(AdditionalBeanBuildItem.builder().setUnremovable()
                    .addBeanClass(SwitchableSecurityCheckStorage.class).build());
            if (capabilities.isPresent(Capability.VERTX_HTTP)) {
                bytecodeTransformers.produce(new BytecodeTransformerBuildItem.Builder()
                        .setClassToTransform(ABSTRACT_PATH_MATCHING_POLICY)
                        .setInputTransformer((className, original) -> withSwitchableHttpPermission(original))
                        .build());
            }
        }
    }

    private static byte[] withSwitchableHttpPermission(byte[] original) {
        ClassFile classFile = ClassFile.of();
        ClassModel model = classFile.parse(original);
        return classFile.transformClass(model, ClassTransform.transformingMethodBodies(
                method -> method.methodName().equalsString("checkPermission")
                        && method.methodType().equalsString(CHECK_PERMISSION_DESCRIPTOR),
                new CodeTransform() {
                    @Override
                    public void atStart(CodeBuilder builder) {
                        Label runOriginal = builder.newLabel();
                        builder.aload(0)
                                .aload(1)
                                .aload(2)
                                .aload(3)
                                .invokestatic(SWITCHABLE_HTTP_PERMISSION_POLICY, "checkPermission",
                                        CHECK_PERMISSION_HOOK)
                                .dup()
                                .ifnull(runOriginal)
                                .areturn()
                                .labelBinding(runOriginal)
                                .pop();
                    }

                    @Override
                    public void accept(CodeBuilder builder, CodeElement element) {
                        builder.with(element);
                    }
                }));
    }

    /**
     * Asks Quarkus for the check of the security annotation of each class, which it otherwise builds only for
     * the methods that have no security annotation of their own.
     */
    @BuildStep(onlyIf = IsTest.class)
    void askForTheSecurityChecksOfClasses(Capabilities capabilities, ApplicationArchivesBuildItem archives,
            BuildProducer<RegisterClassSecurityCheckBuildItem> checksOfClasses) {
        if (!capabilities.isPresent(Capability.SECURITY)) {
            return;
        }
        for (AnnotationInstance annotation : ClassSecurity.checkedWithoutTheMethod(archives.getRootArchive().getIndex())) {
            checksOfClasses.produce(new RegisterClassSecurityCheckBuildItem(annotation.target().asClass().name(), annotation));
        }
    }

    /**
     * Hands the checks of the classes to the switch, which applies the one of the class of a method while the
     * mutant that removes the security annotation of that method is active.
     */
    @BuildStep(onlyIf = IsTest.class)
    void applyTheSecurityCheckOfTheClassWithoutTheOneOfTheMethod(Capabilities capabilities,
            ApplicationArchivesBuildItem archives, Optional<ClassSecurityCheckStorageBuildItem> checksOfClasses,
            BuildProducer<SyntheticBeanBuildItem> syntheticBeans) {
        if (!capabilities.isPresent(Capability.SECURITY)) {
            return;
        }
        Set<DotName> registeredClasses = new HashSet<>();
        for (AnnotationInstance annotation : ClassSecurity.checkedWithoutTheMethod(archives.getRootArchive().getIndex())) {
            DotName className = annotation.target().asClass().name();
            if (!registeredClasses.add(className)) {
                continue;
            }
            Object check = checksOfClasses.map(checks -> checks.getSecurityCheck(className)).orElse(null);
            if (check == null) {
                throw new IllegalStateException("Quarkus did not build the security check of @" + annotation.name()
                        + " on " + className + ", which the mutants of the methods of that class need");
            }
            syntheticBeans.produce(SyntheticBeanBuildItem.configure(SecurityCheck.class).scope(Singleton.class)
                    .unremovable().addQualifier().annotation(Identifier.class).addValue("value", className.toString())
                    .done().runtimeProxy(check).done());
        }
    }

    @BuildStep(onlyIf = IsTest.class)
    void makeValidationSwitchable(Capabilities capabilities, BuildProducer<AdditionalBeanBuildItem> additionalBeans) {
        if (capabilities.isPresent(Capability.HIBERNATE_VALIDATOR)) {
            additionalBeans.produce(AdditionalBeanBuildItem.builder().setUnremovable()
                    .addBeanClass(SwitchableValidator.class).build());
        }
    }

    @BuildStep(onlyIf = IsTest.class)
    void makeTransactionsSwitchable(Capabilities capabilities, BuildProducer<AdditionalBeanBuildItem> additionalBeans,
            BuildProducer<AnnotationsTransformerBuildItem> transformers,
            BuildProducer<UnremovableBeanBuildItem> unremovableBeans) {
        if (!capabilities.isPresent(Capability.TRANSACTIONS)) {
            return;
        }
        unremovableBeans.produce(new UnremovableBeanBuildItem(new Predicate<BeanInfo>() {
            @Override
            public boolean test(BeanInfo bean) {
                return bean instanceof InterceptorInfo interceptor
                        && interceptor.getBindings().stream()
                                .anyMatch(binding -> DotNames.TRANSACTIONAL.equals(binding.name()));
            }
        }));
        additionalBeans.produce(AdditionalBeanBuildItem.builder().setUnremovable()
                .addBeanClasses(SwitchableTransactional.class, SwitchableTransactionOuterInterceptor.class,
                        SwitchableTransactionInnerInterceptor.class)
                .build());
        transformers.produce(new AnnotationsTransformerBuildItem(
                AnnotationTransformation.forMethods()
                        .whenMethod(new Predicate<MethodInfo>() {
                            @Override
                            public boolean test(MethodInfo method) {
                                return method.hasDeclaredAnnotation(DotNames.TRANSACTIONAL);
                            }
                        })
                        .transform(new Consumer<AnnotationTransformation.TransformationContext>() {
                            @Override
                            public void accept(AnnotationTransformation.TransformationContext context) {
                                context.add(AnnotationInstance.builder(DotNames.SWITCHABLE_TRANSACTIONAL).build());
                            }
                        })));
        transformers.produce(new AnnotationsTransformerBuildItem(
                AnnotationTransformation.forClasses()
                        .whenClass(clazz -> clazz.hasDeclaredAnnotation(DotNames.TRANSACTIONAL)
                                && !clazz.hasDeclaredAnnotation(DotNames.INTERCEPTOR))
                        .transform(context -> context
                                .add(AnnotationInstance.builder(DotNames.SWITCHABLE_TRANSACTIONAL).build()))));
    }

    @BuildStep(onlyIf = IsTest.class)
    void makeInterceptorBindingsSwitchable(BuildProducer<BytecodeTransformerBuildItem> bytecodeTransformers) {
        bytecodeTransformers.produce(new BytecodeTransformerBuildItem.Builder()
                .setClassToTransform(InvocationContexts.class.getName())
                .setInputTransformer((className, original) -> withSwitchableInterceptorChain(original))
                .build());
    }

    private static byte[] withSwitchableInterceptorChain(byte[] original) {
        ClassFile classFile = ClassFile.of();
        ClassModel model = classFile.parse(original);
        String performDescriptor = PERFORM_AROUND_INVOKE.descriptorString();
        return classFile.transformClass(model, ClassTransform.transformingMethodBodies(
                method -> method.methodName().equalsString("performAroundInvoke")
                        && method.methodType().equalsString(performDescriptor),
                new CodeTransform() {
                    @Override
                    public void atStart(CodeBuilder builder) {
                        builder.aload(2)
                                .invokestatic(SWITCHABLE_INTERCEPTOR_CHAIN, "filter", INTERCEPTOR_CHAIN_FILTER)
                                .astore(2);
                    }

                    @Override
                    public void accept(CodeBuilder builder, CodeElement element) {
                        builder.with(element);
                    }
                }));
    }

    @BuildStep(onlyIf = IsTest.class)
    void makeMethodBodiesSwitchable(MutationTestingBuildTimeConfig config, ApplicationArchivesBuildItem archives,
            BuildProducer<AdditionalBeanBuildItem> additionalBeans,
            BuildProducer<AnnotationsTransformerBuildItem> transformers) {
        if (!config.mutators().methodBody()) {
            return;
        }
        IndexView index = archives.getRootArchive().getIndex();
        MutantSelection selection = MutantSelection.of(config);
        additionalBeans.produce(AdditionalBeanBuildItem.builder().setUnremovable()
                .addBeanClasses(SwitchableMethodBody.class, SwitchableMethodBodyInterceptor.class)
                .build());
        transformers.produce(new AnnotationsTransformerBuildItem(
                AnnotationTransformation.forClasses()
                        .whenClass(clazz -> MethodBodyDiscovery.isEligibleBeanClass(clazz)
                                && index.getClassByName(clazz.name()) != null
                                && !MutantDiscovery.isPartOfATestClass(index, clazz)
                                && selection.selects(clazz.name().toString()))
                        .transform(context -> context
                                .add(AnnotationInstance.builder(DotNames.SWITCHABLE_METHOD_BODY).build()))));
    }

    /**
     * Lists the mutants of the application for the tests and marks every {@code @QuarkusTest} class, or
     * annotation that carries it, so that JUnit repeats the class for the mutants that its tests reach.
     */
    @BuildStep(onlyIf = IsTest.class)
    void repeatTestClassesForTheMutants(MutationTestingBuildTimeConfig config, Capabilities capabilities,
            ApplicationArchivesBuildItem archives, CombinedIndexBuildItem combinedIndex,
            BeanDiscoveryFinishedBuildItem beanDiscovery, ValidationPhaseBuildItem validationPhase,
            OutputTargetBuildItem outputTarget,
            BuildProducer<GeneratedResourceBuildItem> resources,
            BuildProducer<BytecodeTransformerBuildItem> transformers) {
        if (!config.enabled()) {
            return;
        }
        Path projectDirectory = outputTarget.getOutputDirectory().toAbsolutePath().getParent();
        MutantSelection selection = MutantSelection.of(config, projectDirectory);
        Map<Mutant, Switchability> mutants = MutantDiscovery.mutants(archives.getRootArchive().getIndex(), selection);
        mutants.putAll(InterceptorBindingDiscovery.mutants(archives.getRootArchive().getIndex(),
                validationPhase.getContext(), selection));
        mutants.putAll(MethodBodyDiscovery.mutants(archives.getRootArchive().getIndex(),
                beanDiscovery.getBeans(), selection));
        if (config.mutators().security() && capabilities.isPresent(Capability.VERTX_HTTP)) {
            mutants.putAll(HttpPermissionDiscovery.mutants(ConfigProvider.getConfig()));
        }
        Map<Mutant, String> suppressed = MutantSuppressions.find(archives.getRootArchive().getIndex(), mutants.keySet(),
                config);
        resources.produce(new GeneratedResourceBuildItem(MutationReport.MUTANTS_RESOURCE,
                String.join("\n", MutationReport.lines(MutationReport.of(mutants, suppressed).entries()))
                        .getBytes(StandardCharsets.UTF_8)));

        int maxMutants = config.maxMutants().orElse(RunLimit.NONE);
        if (config.maxMutants().isPresent() && maxMutants < 0) {
            throw new ConfigurationException("quarkus.mutation-testing.max-mutants must not be negative, but was: "
                    + maxMutants);
        }
        RunLimit limit = new RunLimit(maxMutants,
                config.timeBudget().map(Duration::toMillis).orElse((long) RunLimit.NONE));
        int failUnder = config.failUnder().orElse(Thresholds.NONE);
        if (config.failUnder().isPresent() && (failUnder < 0 || failUnder > 100)) {
            throw new ConfigurationException("quarkus.mutation-testing.fail-under must be from 0 to 100, but was: "
                    + failUnder);
        }
        Thresholds thresholds = new Thresholds(failUnder, config.failOnUncovered());
        Path reportDirectory = reportDirectory(config, outputTarget);
        String report = reportDirectory.resolve("mutations.tsv").toString();
        String pitXml = config.report().pitXml()
                .map(path -> outputTarget.getOutputDirectory().resolve(path).toAbsolutePath().toString())
                .orElse("");
        String reportFormats = config.report().formats().stream()
                .map(format -> format.name().toLowerCase(Locale.ROOT))
                .collect(Collectors.joining(","));
        String nonRepeatableTests = config.nonRepeatableTests().name().toLowerCase(Locale.ROOT);
        boolean confirmKills = config.confirmKills();
        try {
            Files.createDirectories(reportDirectory);
            Files.write(reportDirectory.resolve(PitXmlReport.SOURCES_FILE),
                    MutantSources.lines(mutants.keySet(), className -> classFile(archives.getRootArchive(), className)));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write where the mutants are to " + reportDirectory, e);
        }
        for (AnnotationInstance quarkusTest : combinedIndex.getIndex().getAnnotations(DotNames.QUARKUS_TEST)) {
            if (quarkusTest.target().kind() != AnnotationTarget.Kind.CLASS) {
                continue;
            }
            String testClass = quarkusTest.target().asClass().name().toString();
            if (!ClassPatterns.select(config.includeTests().orElse(List.of()), config.excludeTests().orElse(List.of()),
                    testClass)) {
                continue;
            }
            transformers.produce(new BytecodeTransformerBuildItem.Builder()
                    .setClassToTransform(testClass)
                    .setInputTransformer((className, original) -> withMutationRun(original, report, limit, thresholds,
                            pitXml, config.markLikelyEquivalent(), reportFormats, nonRepeatableTests, confirmKills))
                    .build());
        }
    }

    static Path reportDirectory(MutationTestingBuildTimeConfig config, OutputTargetBuildItem outputTarget) {
        return outputTarget.getOutputDirectory().resolve(config.report().directory()).toAbsolutePath();
    }

    static byte[] classFile(ApplicationArchive archive, String className) {
        return archive.apply(tree -> {
            Path file = tree.getPath(className.replace('.', '/') + ".class");
            try {
                return file == null ? null : Files.readAllBytes(file);
            } catch (IOException e) {
                throw new UncheckedIOException("Could not read the class file of " + className, e);
            }
        });
    }

    private static byte[] withMutationRun(byte[] original, String report, RunLimit limit, Thresholds thresholds,
            String pitXml, boolean markLikelyEquivalent, String reportFormats, String nonRepeatableTests,
            boolean confirmKills) {
        ClassFile classFile = ClassFile.of();
        ClassModel model = classFile.parse(original);
        List<Annotation> annotations = new ArrayList<>(model.findAttribute(Attributes.runtimeVisibleAnnotations())
                .map(RuntimeVisibleAnnotationsAttribute::annotations).orElse(List.of()));
        annotations.add(Annotation.of(MUTATION_RUN, AnnotationElement.ofString("report", report),
                AnnotationElement.ofInt("maxMutants", limit.maxMutants()),
                AnnotationElement.ofLong("timeBudgetMillis", limit.timeBudgetMillis()),
                AnnotationElement.ofInt("failUnder", thresholds.failUnder()),
                AnnotationElement.ofBoolean("failOnUncovered", thresholds.failOnUncovered()),
                AnnotationElement.ofString("pitXml", pitXml),
                AnnotationElement.ofBoolean("markLikelyEquivalent", markLikelyEquivalent),
                AnnotationElement.ofString("reportFormats", reportFormats),
                AnnotationElement.ofString("nonRepeatableTests", nonRepeatableTests),
                AnnotationElement.ofBoolean("confirmKills", confirmKills)));
        return classFile.transformClass(model, ClassTransform
                .dropping(element -> element instanceof RuntimeVisibleAnnotationsAttribute)
                .andThen(ClassTransform.endHandler(builder -> builder
                        .with(RuntimeVisibleAnnotationsAttribute.of(annotations)))));
    }
}
