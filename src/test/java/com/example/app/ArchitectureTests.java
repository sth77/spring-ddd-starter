package com.example.app;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.all;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static java.util.function.Predicate.not;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.app.common.model.Command;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaPackage;
import com.tngtech.archunit.core.domain.properties.HasAnnotations;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.AbstractClassesTransformer;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ClassesTransformer;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.annotation.security.DenyAll;
import jakarta.annotation.security.PermitAll;
import jakarta.annotation.security.RolesAllowed;
import jakarta.persistence.AssociationOverride;
import jakarta.persistence.AssociationOverrides;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.AttributeOverrides;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.Enumerated;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.JoinTable;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.MapKeyJoinColumns;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.PrimaryKeyJoinColumns;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.SecondaryTables;
import jakarta.persistence.Table;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.val;
import org.jmolecules.archunit.JMoleculesArchitectureRules;
import org.jmolecules.archunit.JMoleculesDddRules;
import org.jmolecules.architecture.onion.simplified.ApplicationRing;
import org.jmolecules.architecture.onion.simplified.DomainRing;
import org.jmolecules.architecture.onion.simplified.InfrastructureRing;
import org.jmolecules.ddd.types.AggregateRoot;
import org.jspecify.annotations.NullMarked;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.rest.webmvc.RepositoryRestController;
import org.springframework.resilience.annotation.ConcurrencyLimit;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.access.annotation.Secured;
import org.springframework.security.access.prepost.PostAuthorize;
import org.springframework.security.access.prepost.PostFilter;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.access.prepost.PreFilter;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;

/**
 * Executes the architecture rules against the production code. The {@link AnalyzeClasses} annotation is what
 * actually makes ArchUnit's JUnit engine pick up and run the {@link ArchTest} members below — without it the
 * rules are silently skipped.
 */
@AnalyzeClasses(packagesOf = SampleApplication.class, importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTests {

    @ArchTest
    static final ArchRule dddRules = JMoleculesDddRules.all();

    @ArchTest
    static final ArchRule onion = JMoleculesArchitectureRules.ensureOnionSimple();

    @ArchTest
    static final ArchRule noEnumeratedFields = noFields()
            .should().beAnnotatedWith(Enumerated.class)
            .because("enums are mapped by name globally by StringEnumTypeContributor, so no attribute needs"
                    + " @Enumerated - which would either break on constant reordering (ordinal default) or"
                    + " scatter persistence annotations over the domain model");

    @ArchTest
    static final ArchRule noEnumeratedMethods = noMethods()
            .should().beAnnotatedWith(Enumerated.class)
            .because("enums are mapped by name globally by StringEnumTypeContributor");

    /**
     * {@code SecuredAggregateCommands} derives HAL command-link visibility from the {@code @Secured}
     * annotation on the operations-controller method handling the command. Any other security annotation
     * would be enforced at invocation time but stay invisible to the link layer, so links and
     * authorization would silently drift apart: the link is offered to every user, the call then fails.
     */
    @ArchTest
    static final ArchRule onlySecuredOnOperationsControllers = noMethods()
            .that().areDeclaredInClassesThat().areAnnotatedWith(RepositoryRestController.class)
            .should().beAnnotatedWith(PreAuthorize.class)
            .orShould().beAnnotatedWith(PostAuthorize.class)
            .orShould().beAnnotatedWith(PreFilter.class)
            .orShould().beAnnotatedWith(PostFilter.class)
            .orShould().beAnnotatedWith(RolesAllowed.class)
            .orShould().beAnnotatedWith(PermitAll.class)
            .orShould().beAnnotatedWith(DenyAll.class)
            .because("operations controllers must declare roles exclusively via @Secured, the single"
                    + " source SecuredAggregateCommands reads to decide HAL command-link visibility");

    /**
     * The rule above forbids the wrong annotation but says nothing about none at all, and an unannotated
     * operation is the more dangerous case: it is reachable by every authenticated user, and
     * {@code SecuredAggregateCommands} treats "no required role" as "allowed", so its HAL link is offered to
     * everyone as well. Read mappings are exempt - only state changes must name the role they require.
     */
    @ArchTest
    static final ArchRule stateChangingOperationsAreSecured = methods()
            .that().areDeclaredInClassesThat().areAnnotatedWith(RepositoryRestController.class)
            .and().arePublic()
            .and(aStateChangingMapping())
            .should().beAnnotatedWith(Secured.class)
            .because("an operation without @Secured is silently open to every authenticated user and its HAL"
                    + " command link is shown to all of them");

    private static DescribedPredicate<JavaMethod> aStateChangingMapping() {
        return DescribedPredicate.describe(
                "annotated with a state-changing request mapping",
                method -> Stream.of(PostMapping.class, PutMapping.class, PatchMapping.class, DeleteMapping.class)
                        .anyMatch(method::isAnnotatedWith));
    }

    /**
     * Aggregates change state exclusively through business operations that take a command: no setters, no
     * loose parameter lists. Read accessors (get/is), the {@code can(...)} guard and the {@code Object}
     * methods are exempt; static factories are covered by the sealed command pattern itself
     * ({@code create} takes the Create command).
     */
    @ArchTest
    static final ArchRule aggregateOperationsTakeCommands = methods()
            .that().areDeclaredInClassesThat().areAssignableTo(AggregateRoot.class)
            .and().arePublic()
            .and().areNotStatic()
            .and(DescribedPredicate.not(accessorGuardOrObjectMethod()))
            .should(takeExactlyOneCommandParameter())
            .because("aggregate state changes go through commands only (see INSTRUCTIONS.md,"
                    + " 'Adding business operations')");

    private static DescribedPredicate<JavaMethod> accessorGuardOrObjectMethod() {
        return DescribedPredicate.describe(
                "a get/is accessor, the can() guard, or an Object method",
                method -> method.getName().startsWith("get")
                        || method.getName().startsWith("is")
                        || method.getName().equals("can")
                        || method.getName().equals("toString")
                        || method.getName().equals("equals")
                        || method.getName().equals("hashCode"));
    }

    private static ArchCondition<JavaMethod> takeExactlyOneCommandParameter() {
        return new ArchCondition<>("take the operation's command as their only parameter") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                val parameters = method.getRawParameterTypes();
                val satisfied = parameters.size() == 1 && parameters.get(0).isAssignableTo(Command.class);
                events.add(new SimpleConditionEvent(
                        method,
                        satisfied,
                        method.getFullName()
                                + (satisfied
                                        ? " takes its command as the only parameter"
                                        : " must take its command as the only parameter")));
            }
        };
    }

    /**
     * Annotations that pin a domain type to a physical schema name. The jMolecules byte-buddy transform adds the
     * structural JPA annotations ({@code @Entity}, {@code @Embeddable}, {@code @EmbeddedId}, ...) to the compiled
     * classes, so a blanket ban on {@code jakarta.persistence} would fail against the transformed bytecode; these
     * are the ones only a developer writes.
     *
     * <p>
     * The {@code @...Overrides} containers have to be listed next to the repeatable annotations they wrap: two
     * {@code @AttributeOverride}s on one attribute compile to a single {@code @AttributeOverrides}, which is not
     * annotated with the member type. {@code @AttributeOverride} matters most of all here - it is the one way to
     * rename the column of an embedded value object, so it is the escape hatch this rule exists to close.
     */
    private static final List<Class<? extends Annotation>> PHYSICAL_MAPPING_ANNOTATIONS = List.of(
            Table.class, SecondaryTable.class, SecondaryTables.class,
            Column.class, OrderColumn.class,
            JoinColumn.class, JoinColumns.class, JoinTable.class,
            CollectionTable.class,
            MapKeyColumn.class, MapKeyJoinColumn.class, MapKeyJoinColumns.class,
            AttributeOverride.class, AttributeOverrides.class,
            AssociationOverride.class, AssociationOverrides.class,
            PrimaryKeyJoinColumn.class, PrimaryKeyJoinColumns.class);

    /**
     * The physical schema is none of the domain's business: a column or table name belongs to the naming
     * strategies, which are also the one place where the mapping and the hand-written Flyway schema can be kept
     * in agreement. The usual reason to reach for {@code @Table} or {@code @Column} is a name that collides with
     * a SQL keyword ("order"); see the rule's message for the ways to solve that without annotating the model.
     */
    @ArchTest
    static void domainRingShouldNotNameSchemaObjects(JavaClasses classes) {
        val violations = classes.stream()
                .filter(ArchitectureTests::residesInDomainRing)
                .flatMap(c -> Stream.<HasAnnotations<?>>concat(Stream.of(c), c.getMembers().stream()))
                .flatMap(annotated -> PHYSICAL_MAPPING_ANNOTATIONS.stream()
                        .filter(annotated::isAnnotatedWith)
                        .map(annotation -> "%s is annotated with @%s - a physical schema name in the domain ring."
                                .formatted(annotated.getDescription(), annotation.getSimpleName())))
                .toList();
        assertThat(violations).as("violations - resolve a keyword collision by overriding Spring Boot's default"
                + " PhysicalNamingStrategy (PhysicalNamingStrategySnakeCaseImpl), by enabling"
                + " hibernate.auto_quote_keyword, or in META-INF/orm.xml instead").isEmpty();
    }

    /**
     * Every {@code app} package declares {@code @ApplicationRing} and every {@code web} package
     * {@code @InfrastructureRing} on itself: an unmarked one inherits the ring of its feature package (usually
     * {@code @DomainRing}), which hides onion violations and keeps its services out of the units of work
     * ({@code common.transaction}).
     */
    @ArchTest
    static final ArchRule appAndWebPackagesDeclareTheirRing = appAndWebPackagesDeclareTheirRing(
            SampleApplication.class.getPackageName());

    /** {@link #appAndWebPackagesDeclareTheirRing} for the tree of {@code rootPackage}. */
    static ArchRule appAndWebPackagesDeclareTheirRing(String rootPackage) {
        return all(packagesInTreeOf(rootPackage))
                .should(new ArchCondition<>("declare @ApplicationRing if named app, @InfrastructureRing if named web") {
                    @Override
                    public void check(JavaPackage pkg, ConditionEvents events) {
                        if (pkg.getName().equals(rootPackage)) {
                            return; // the root of the tree may well be named app, as com.example.app is
                        }
                        val ring = switch (pkg.getRelativeName()) {
                            case "app" -> ApplicationRing.class;
                            case "web" -> InfrastructureRing.class;
                            default -> null;
                        };
                        if (ring == null) {
                            return;
                        }
                        val satisfied = pkg.isAnnotatedWith(ring);
                        events.add(new SimpleConditionEvent(pkg, satisfied, pkg.getDescription()
                                + (satisfied ? " is" : " is not") + " annotated with @" + ring.getSimpleName()));
                    }
                });
    }

    /**
     * Retries go through {@code @Retriable} ({@code common.transaction}): Spring's resilience annotations
     * ({@code @Retryable}, {@code @ConcurrencyLimit}) are not activated, so they would silently do nothing.
     */
    @ArchTest
    static final ArchRule retriesUseRetriable = CompositeArchRule
            .of(noMethods()
                    .should().beAnnotatedWith(Retryable.class)
                    .orShould().beMetaAnnotatedWith(Retryable.class)
                    .orShould().beAnnotatedWith(ConcurrencyLimit.class)
                    .orShould().beMetaAnnotatedWith(ConcurrencyLimit.class))
            .and(noClasses()
                    .should().beAnnotatedWith(Retryable.class)
                    .orShould().beMetaAnnotatedWith(Retryable.class)
                    .orShould().beAnnotatedWith(ConcurrencyLimit.class)
                    .orShould().beMetaAnnotatedWith(ConcurrencyLimit.class))
            .because("units of work retry through @Retriable (common.transaction); Spring's resilience annotations"
                    + " are inactive");

    /**
     * A Spring component of the application ring with public methods is not final (a record is final too): the
     * units of work reach it through a subclass proxy, which a final class cannot have, so its methods would run
     * without the transaction and retry of {@code common.transaction}. Nor does it have a final method, declared or
     * inherited: the proxy cannot override it, so it would run on the proxy itself, whose fields are null.
     */
    @ArchTest
    static final ArchRule applicationServicesAreProxyable = classes()
            .that(new DescribedPredicate<>("are Spring components of the application ring with public methods") {
                @Override
                public boolean test(JavaClass type) {
                    return (type.isAnnotatedWith(Component.class) || type.isMetaAnnotatedWith(Component.class))
                            && !type.isAnnotatedWith(Configuration.class)
                            && !type.isMetaAnnotatedWith(Configuration.class)
                            && !type.isAnnotatedWith(ConfigurationProperties.class)
                            && residesInApplicationRing(type)
                            && type.getAllMethods()
                                    .stream()
                                    .anyMatch(m -> !m.getOwner().isEquivalentTo(Object.class)
                                            && m.getModifiers().contains(JavaModifier.PUBLIC)
                                            && !m.getModifiers().contains(JavaModifier.STATIC));
                }
            })
            .should(new ArchCondition<>("neither be final nor have non-private final methods") {
                @Override
                public void check(JavaClass type, ConditionEvents events) {
                    if (type.getModifiers().contains(JavaModifier.FINAL)) {
                        events.add(SimpleConditionEvent.violated(type, type.getDescription() + " is final"));
                        return;
                    }
                    type.getAllMethods()
                            .stream()
                            .filter(m -> !m.getOwner().isEquivalentTo(Object.class)
                                    && m.getModifiers().contains(JavaModifier.FINAL)
                                    && !m.getModifiers().contains(JavaModifier.PRIVATE)
                                    && !m.getModifiers().contains(JavaModifier.STATIC))
                            .forEach(m -> events.add(SimpleConditionEvent.violated(type,
                                    type.getDescription() + " has the final method " + m.getFullName())));
                }
            })
            .because("a subclass proxy adds the transaction and retry (common.transaction): a final class cannot have"
                    + " one, and a final method runs on the proxy itself, whose fields are null")
            .allowEmptyShould(true); // the starter has no application service yet

    /**
     * A {@code @TransactionalEventListener} of the application ring that runs after the transaction completed does
     * not rely on the {@code REQUIRED} default of {@code common.transaction}: it would join the completed
     * transaction, which is still bound to the thread, and lose its changes without an error. Spring rejects
     * {@code REQUIRED} at startup only where {@code @Transactional} is declared, so it does not see the default.
     */
    @ArchTest
    static final ArchRule transactionalEventListenersLeaveTheCompletedTransaction = methods()
            .that(new DescribedPredicate<>("are transactional event listeners of the application ring") {
                @Override
                public boolean test(JavaMethod method) {
                    return (method.isAnnotatedWith(TransactionalEventListener.class)
                            || method.isMetaAnnotatedWith(TransactionalEventListener.class))
                            && residesInApplicationRing(method.getOwner());
                }
            })
            .should(new ArchCondition<>("run before commit, asynchronously, or in REQUIRES_NEW or NOT_SUPPORTED") {
                @Override
                public void check(JavaMethod method, ConditionEvents events) {
                    if (!leavesTheCompletedTransaction(method.reflect())) {
                        events.add(SimpleConditionEvent.violated(method,
                                method.getDescription() + " joins the completed transaction"));
                    }
                }
            })
            .because("changes made in a completed transaction are lost; use @RetryableApplicationModuleListener or"
                    + " declare @Transactional(propagation = REQUIRES_NEW)")
            .allowEmptyShould(true);

    private static boolean leavesTheCompletedTransaction(Method method) {
        val listener = AnnotatedElementUtils.findMergedAnnotation(method, TransactionalEventListener.class);
        if (listener != null && listener.phase() == TransactionPhase.BEFORE_COMMIT) {
            return true;
        }
        val type = method.getDeclaringClass();
        if (AnnotatedElementUtils.hasAnnotation(method, Async.class)
                || AnnotatedElementUtils.hasAnnotation(type, Async.class)) {
            return true; // no transaction is bound to the thread it runs on
        }
        var transactional = AnnotatedElementUtils.findMergedAnnotation(method, Transactional.class);
        if (transactional == null) {
            transactional = AnnotatedElementUtils.findMergedAnnotation(type, Transactional.class);
        }
        return transactional != null
                && (transactional.propagation() == Propagation.REQUIRES_NEW
                        || transactional.propagation() == Propagation.NOT_SUPPORTED);
    }

    /**
     * A ring annotation on a package covers its subpackages too - that is why {@code sample.web} has to declare
     * {@code @InfrastructureRing} to escape the {@code @DomainRing} of {@code sample}. Testing the class's own
     * package alone would therefore exempt every future domain subpackage from the rule above, so walk outwards
     * until some ring claims the class.
     */
    private static boolean residesInDomainRing(JavaClass type) {
        for (var pkg = Optional.of(type.getPackage()); pkg.isPresent(); pkg = pkg.get().getParent()) {
            if (pkg.get().isAnnotatedWith(DomainRing.class)) {
                return true;
            }
            if (pkg.get().isAnnotatedWith(ApplicationRing.class)
                    || pkg.get().isAnnotatedWith(InfrastructureRing.class)) {
                return false;
            }
        }
        return false;
    }

    /** The nearest package that declares a ring, walking outwards, declares the application ring. */
    private static boolean residesInApplicationRing(JavaClass type) {
        for (var pkg = Optional.of(type.getPackage()); pkg.isPresent(); pkg = pkg.get().getParent()) {
            if (pkg.get().isAnnotatedWith(ApplicationRing.class)) {
                return true;
            }
            if (pkg.get().isAnnotatedWith(DomainRing.class) || pkg.get().isAnnotatedWith(InfrastructureRing.class)) {
                return false;
            }
        }
        return false;
    }

    /** The root package and all its subpackages; nothing when the imported classes do not contain the root. */
    private static ClassesTransformer<JavaPackage> packagesInTreeOf(String rootPackage) {
        return new AbstractClassesTransformer<>("packages in the tree of " + rootPackage) {
            @Override
            public Iterable<JavaPackage> doTransform(JavaClasses classes) {
                if (!classes.containPackage(rootPackage)) {
                    return List.of();
                }
                val root = classes.getPackage(rootPackage);
                return Stream.concat(Stream.of(root), root.getSubpackagesInTree().stream())
                        .toList();
            }
        };
    }

    @ArchTest
    static void packagesShouldBeAnnotatedWithNullMarked(JavaClasses classes) {
        val rootPackage = classes.getPackage(SampleApplication.class.getPackageName());
        val violations = Stream.concat(Stream.of(rootPackage), rootPackage.getSubpackagesInTree().stream())
                .filter(p -> p.getClasses().stream()
                        .anyMatch(not(c -> c.getSimpleName().equals("package-info"))))
                .filter(not(p -> p.isAnnotatedWith(NullMarked.class)))
                .map(p -> p.getDescription() + " is not annotated with @NullMarked");
        assertThat(violations).as("violations").isEmpty();
    }

    @ArchTest
    static void emptyPackagesShouldNotBeAnnotatedWithNullMarked(JavaClasses classes) {
        val rootPackage = classes.getPackage(SampleApplication.class.getPackageName());
        val violations = Stream.concat(Stream.of(rootPackage), rootPackage.getSubpackagesInTree().stream())
                .filter(p -> p.getClasses().stream().allMatch(c -> c.getSimpleName().equals("package-info")))
                .filter(p -> p.isAnnotatedWith(NullMarked.class))
                .map(p -> p.getDescription() + " is unnecessarily annotated with @NullMarked");
        assertThat(violations).as("violations").isEmpty();
    }
}
