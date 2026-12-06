package com.masterenglish.api;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.INTERFACES;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

class LayerArchitectureTests {
    private static final ClassFileImporter IMPORTER =
            new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS);
    private static final JavaClasses MODULES =
            IMPORTER.importPackages("com.masterenglish.api.modules");

    @Test
    void controllersGoThroughServicesInsteadOfPersistenceTypes() {
        noClasses()
                .that()
                .resideInAPackage("..controller..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "..repository..", "..persistence..", "..entity..", "..service.impl..")
                .check(MODULES);
    }

    @Test
    void controllersUseServiceInterfaces() {
        noClasses()
                .that()
                .resideInAPackage("..controller..")
                .should()
                .dependOnClassesThat(resideInAPackage("..service..").and(INTERFACES.negate()))
                .check(MODULES);
    }

    @Test
    void businessServicesDoNotDependOnControllersOrPersistenceAdapters() {
        noClasses()
                .that()
                .resideInAPackage("..service..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("..controller..", "..persistence..")
                .check(MODULES);
    }

    @Test
    void repositoriesAndEntitiesDoNotCallTheUpperLayers() {
        noClasses()
                .that()
                .resideInAnyPackage("..repository..", "..persistence..", "..entity..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("..controller..", "..service..")
                .check(MODULES);
    }

    @Test
    void dtosDoNotExposePersistenceTypes() {
        noClasses()
                .that()
                .resideInAPackage("..dto..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "..repository..", "..persistence..", "..entity..", "..service..")
                .check(MODULES);
    }

    @Test
    void repositoryPackagesDeclareOnlyAnnotatedJpaRepositoryInterfaces() {
        classes()
                .that()
                .resideInAPackage("..repository")
                .and()
                .areTopLevelClasses()
                .should()
                .beInterfaces()
                .andShould()
                .beAssignableTo(JpaRepository.class)
                .andShould()
                .beAnnotatedWith(Repository.class)
                .check(MODULES);
    }

    @Test
    void servicesDeclareTransactionsAtMethodLevel() {
        noClasses()
                .that()
                .resideInAPackage("..service..")
                .should()
                .beAnnotatedWith(Transactional.class)
                .check(MODULES);
    }

    @Test
    void servicesDoNotExecuteSqlOrAccessEntityManagersDirectly() {
        noClasses()
                .that()
                .resideInAPackage("..service..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("org.springframework.jdbc..", "jakarta.persistence..")
                .check(MODULES);
    }

    @Test
    void databaseAccessGoesThroughSpringDataRepositories() {
        JavaClasses application = IMPORTER.importPackages("com.masterenglish.api");
        noClasses()
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("org.springframework.jdbc..")
                .check(application);
        // Session-scoped advisory locks need a dedicated JDBC connection; keep it in persistence.
        noClasses()
                .that()
                .resideOutsideOfPackage("..infrastructure.persistence..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("java.sql..", "javax.sql..")
                .check(application);
        noClasses()
                .that()
                .resideOutsideOfPackage("..infrastructure.persistence..")
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName("jakarta.persistence.EntityManager")
                .check(application);
    }

    @Test
    void serviceImplementationsLiveInImplPackages() {
        classes()
                .that()
                .haveSimpleNameEndingWith("Impl")
                .should()
                .resideInAPackage("..service.impl..")
                .check(MODULES);
    }

    @Test
    void businessModulesHaveNoDirectDependenciesOnEachOther() {
        SlicesRuleDefinition.slices()
                .matching("com.masterenglish.api.modules.(*)..")
                .should()
                .notDependOnEachOther()
                .check(MODULES);
    }

    @Test
    void businessModulesUseOnlyMvcPackages() {
        assertThat(MODULES.stream().filter(type -> !type.getSimpleName().equals("package-info")))
                .allSatisfy(
                        type ->
                                assertThat(type.getPackageName())
                                        .matches(
                                                "com\\.masterenglish\\.api\\.modules\\.[a-z]+\\."
                                                        + "(controller|dto\\.(request|response)|entity|"
                                                        + "repository(\\.fragment)?|service(\\.impl)?)"));
    }

    @Test
    void httpRequestAndResponseClassesLiveInTheirDtoPackages() {
        classes()
                .that()
                .haveSimpleNameEndingWith("Request")
                .should()
                .resideInAPackage("..dto.request..")
                .check(MODULES);
        classes()
                .that()
                .haveSimpleNameEndingWith("Response")
                .should()
                .resideInAPackage("..dto.response..")
                .check(MODULES);
    }

    @Test
    void sealRecordsNeverReachHttpLayer() {
        noClasses()
                .that()
                .resideInAnyPackage("..controller..", "..dto..")
                .should()
                .dependOnClassesThat()
                .haveNameMatching(
                        "com\\.masterenglish\\.api\\.common\\.events\\.PracticeEvents\\$Seal.*")
                .check(MODULES);
    }

    @Test
    void eventContractsCarryOnlyPlainTypes() {
        noClasses()
                .that()
                .resideInAPackage("..common.events..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("..modules..", "jakarta.persistence..")
                .check(IMPORTER.importPackages("com.masterenglish.api"));
    }

    @Test
    void onlyResultsCreatesAttemptSubmitted() {
        noClasses()
                .that()
                .resideOutsideOfPackages("..modules.results..", "..common.events..")
                .should()
                .callConstructor(
                        com.masterenglish.api.common.events.ResultsEvents.AttemptSubmitted.class,
                        java.util.UUID.class,
                        java.util.UUID.class,
                        java.util.UUID.class,
                        String.class,
                        String.class,
                        String.class,
                        java.time.Instant.class,
                        java.time.Instant.class,
                        java.util.List.class)
                .check(IMPORTER.importPackages("com.masterenglish.api"));
    }

    @Test
    void moduleListenersLiveInServiceImplAndTakeEventContracts() {
        com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods()
                .that()
                .areAnnotatedWith(
                        org.springframework.modulith.events.ApplicationModuleListener.class)
                .should()
                .beDeclaredInClassesThat()
                .resideInAPackage("..modules.*.service.impl..")
                .andShould(takeOneEventContract())
                .check(MODULES);
    }

    private static com.tngtech.archunit.lang.ArchCondition<
                    com.tngtech.archunit.core.domain.JavaMethod>
            takeOneEventContract() {
        return new com.tngtech.archunit.lang.ArchCondition<>(
                "take a single parameter from common.events") {
            @Override
            public void check(
                    com.tngtech.archunit.core.domain.JavaMethod method,
                    com.tngtech.archunit.lang.ConditionEvents events) {
                var parameters = method.getRawParameterTypes();
                boolean valid =
                        parameters.size() == 1
                                && parameters
                                        .get(0)
                                        .getPackageName()
                                        .startsWith("com.masterenglish.api.common.events");
                events.add(
                        new com.tngtech.archunit.lang.SimpleConditionEvent(
                                method, valid, method.getFullName()));
            }
        };
    }
}
