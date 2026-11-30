package io.floci.az.services.arm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ManagementLockListPathTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "subscriptions/sub/providers/Microsoft.Authorization/locks",
            "subscriptions/sub/resourceGroups/rg/providers/Microsoft.Authorization/locks?api-version=2016-09-01",
            "subscriptions/sub/resourcegroups/rg/providers/Microsoft.Compute/virtualMachines/vm"
                    + "/providers/Microsoft.Authorization/locks",
            "/subscriptions/sub/providers/microsoft.authorization/locks",
            "//subscriptions/sub/providers/Microsoft.Authorization/locks/",
            "subscriptions/sub/providers/Microsoft.Authorization/locks/?api-version=2016-09-01"
    })
    @DisplayName("Lock lists at subscription, resource-group and resource scope are recognised")
    void recognisesLockLists(String path) {
        assertTrue(ArmHandler.isManagementLockListPath(path));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "/",
            "subscriptions/sub",
            "subscriptions/providers/Microsoft.Authorization/locks",
            "subscriptions/sub/providers/Microsoft.Authorization/locks/my-lock",
            "subscriptions/sub/providers/Microsoft.Authorization/roleAssignments",
            "tenants/t/providers/Microsoft.Authorization/locks"
    })
    @DisplayName("Other paths, including a single lock, are not lock lists")
    void rejectsOtherPaths(String path) {
        assertFalse(ArmHandler.isManagementLockListPath(path));
    }

    @Test
    @DisplayName("A null path is not a lock list")
    void rejectsNull() {
        assertFalse(ArmHandler.isManagementLockListPath(null));
    }

    @Test
    @DisplayName("A long crafted path is answered at once")
    void answersALongCraftedPathQuickly() {
        String crafted = "subscriptions/a/providers/microsoft.authorization/locks?"
                + "a".repeat(100_000) + "/providers/microsoft.authorization/locks?";
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> ArmHandler.isManagementLockListPath(crafted));
    }
}
