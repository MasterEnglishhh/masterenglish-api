package com.masterenglish.api.m05;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaParameterizedType;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Ensures JPA relationship annotations never cross module boundaries and results stays flat. */
class CrossModuleRelationTests {

    private static final JavaClasses MODULES =
            new ClassFileImporter()
                    .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                    .importPackages("com.masterenglish.api.modules");

    @Test
    void noJpaRelationsAcrossModules() {
        List<String> violations = new ArrayList<>();
        for (JavaClass owner : MODULES) {
            String ownerModule = moduleOf(owner.getPackageName());
            for (JavaField field : owner.getFields()) {
                if (!isJpaRelation(field)) {
                    continue;
                }
                JavaClass target = targetEntityType(field);
                String targetPkg = target.getPackageName();
                if (!targetPkg.startsWith("com.masterenglish.api.modules.")
                        || !moduleOf(targetPkg).equals(ownerModule)) {
                    violations.add(
                            owner.getFullName()
                                    + "#"
                                    + field.getName()
                                    + " -> "
                                    + target.getFullName());
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    @Test
    void noRelationsAtAllInResults() {
        List<String> violations = new ArrayList<>();
        for (JavaClass owner : MODULES) {
            if (!owner.getPackageName()
                    .startsWith("com.masterenglish.api.modules.results.entity")) {
                continue;
            }
            for (JavaField field : owner.getFields()) {
                if (isJpaRelation(field)) {
                    violations.add(owner.getFullName() + "#" + field.getName());
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    private static boolean isJpaRelation(JavaField field) {
        return field.isAnnotatedWith(ManyToOne.class)
                || field.isAnnotatedWith(OneToMany.class)
                || field.isAnnotatedWith(OneToOne.class)
                || field.isAnnotatedWith(ManyToMany.class);
    }

    private static JavaClass targetEntityType(JavaField field) {
        JavaClass raw = field.getRawType();
        if (raw.isAssignableTo(Collection.class)
                && field.getType() instanceof JavaParameterizedType pt) {
            List<JavaType> args = pt.getActualTypeArguments();
            if (!args.isEmpty()) {
                return args.get(0).toErasure();
            }
        }
        return raw;
    }

    private static String moduleOf(String packageName) {
        String prefix = "com.masterenglish.api.modules.";
        String rest = packageName.substring(prefix.length());
        int dot = rest.indexOf('.');
        return dot >= 0 ? rest.substring(0, dot) : rest;
    }
}
