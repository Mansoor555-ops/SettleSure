package com.settlesure;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class ModuleBoundaryTest {

    private static final List<String> MODULES = List.of(
            "instruction", "idempotency", "dispatch", "rail",
            "evidence", "resolution", "ledger", "settlement",
            "reconciliation", "investigation", "approval", "audit",
            "messaging", "monitoring", "security", "customer"
    );

    @Test
    void modulesMustNotAccessOtherModulesInternalPackages() {
        JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.settlesure");

        for (String targetModule : MODULES) {
            noClasses()
                    .that().resideOutsideOfPackage("com.settlesure." + targetModule + "..")
                    .should().dependOnClassesThat().resideInAPackage("com.settlesure." + targetModule + ".internal..")
                    .allowEmptyShould(true)
                    .check(classes);
        }
    }
}
