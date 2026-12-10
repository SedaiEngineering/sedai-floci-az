package io.floci.az.services.vm;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

/**
 * Quarkus-level tests for {@link VmHandler}, exercising the Microsoft.Compute/virtualMachines
 * ARM surface in mocked mode (no Docker).
 */
@QuarkusTest
@DisplayName("VmHandler — lifecycle and power state (mocked mode)")
@SuppressWarnings("unused")
class VmHandlerTest {

    private static final String SUB  = "test-sub-vm";
    private static final String RG   = "test-rg-vm";
    private static final String API  = "?api-version=2024-11-01";
    private static final String BASE =
            "/subscriptions/" + SUB + "/resourceGroups/" + RG + "/providers/Microsoft.Compute";

    private static final String CREATE_BODY = """
            {
              "location": "eastus",
              "tags": {"env": "test"},
              "properties": {
                "hardwareProfile": {"vmSize": "Standard_D2s_v3"},
                "storageProfile": {
                  "imageReference": {
                    "publisher": "Canonical",
                    "offer": "0001-com-ubuntu-server-jammy",
                    "sku": "22_04-lts",
                    "version": "latest"
                  },
                  "osDisk": {"createOption": "FromImage", "name": "myOsDisk"}
                },
                "osProfile": {"adminUsername": "azureuser", "computerName": "myvm"},
                "networkProfile": {
                  "networkInterfaces": [
                    {"id": "/subscriptions/test-sub-vm/resourceGroups/test-rg-vm/providers/Microsoft.Network/networkInterfaces/myvm-nic"}
                  ]
                }
              }
            }
            """;

    @BeforeEach
    void reset() {
        given().post("/_floci/state/reset").then().statusCode(200);
    }

    private void createVm(String vmName) {
        given().contentType("application/json").body(CREATE_BODY)
                .when().put(BASE + "/virtualMachines/" + vmName + API)
                .then().statusCode(201);
    }

    private Response patchVm(String vmName, String body) {
        return given().contentType("application/json").body(body)
                .when().patch(BASE + "/virtualMachines/" + vmName + API);
    }

    @Test
    @DisplayName("GET unknown VM returns 404 ResourceNotFound")
    void getUnknownVmReturns404() {
        given().when().get(BASE + "/virtualMachines/no-such-vm" + API)
                .then().statusCode(404)
                .body("error.code", equalTo("ResourceNotFound"));
    }

    @Test
    @DisplayName("PUT creates VM (201) with Succeeded state and echoed properties")
    void createVmReturns201() {
        given().contentType("application/json").body(CREATE_BODY)
                .when().put(BASE + "/virtualMachines/vm1" + API)
                .then().statusCode(201)
                .body("name", equalTo("vm1"))
                .body("type", equalTo("Microsoft.Compute/virtualMachines"))
                .body("location", equalTo("eastus"))
                .body("tags.env", equalTo("test"))
                .body("properties.provisioningState", equalTo("Succeeded"))
                .body("properties.vmId", not(emptyOrNullString()))
                .body("properties.hardwareProfile.vmSize", equalTo("Standard_D2s_v3"))
                .body("properties.osProfile.adminUsername", equalTo("azureuser"));
    }

    @Test
    @DisplayName("PUT existing VM returns 200 (update)")
    void updateVmReturns200() {
        createVm("vm1");
        given().contentType("application/json").body(CREATE_BODY)
                .when().put(BASE + "/virtualMachines/vm1" + API)
                .then().statusCode(200);
    }

    @Test
    @DisplayName("PATCH hardwareProfile.vmSize resizes the VM and keeps the other properties")
    void patchVmSizeResizesVm() {
        createVm("vm-resize");
        given().contentType("application/json")
                .body("""
                        {"properties": {"hardwareProfile": {"vmSize": "Standard_B2s"}}}
                        """)
                .when().patch(BASE + "/virtualMachines/vm-resize" + API)
                .then().statusCode(200)
                .body("properties.hardwareProfile.vmSize", equalTo("Standard_B2s"));

        given().when().get(BASE + "/virtualMachines/vm-resize" + API)
                .then().statusCode(200)
                .body("properties.hardwareProfile.vmSize", equalTo("Standard_B2s"))
                .body("properties.storageProfile.osDisk.name", equalTo("myOsDisk"))
                .body("properties.osProfile.computerName", equalTo("myvm"))
                .body("properties.provisioningState", equalTo("Succeeded"));
    }

    @Test
    @DisplayName("PATCH without tags (a resize) keeps the VM's tags")
    void patchWithoutTagsKeepsTags() {
        createVm("vm-keep-tags");
        given().contentType("application/json")
                .body("""
                        {"properties": {"hardwareProfile": {"vmSize": "Standard_B2s"}}}
                        """)
                .when().patch(BASE + "/virtualMachines/vm-keep-tags" + API)
                .then().statusCode(200)
                .body("tags.env", equalTo("test"));

        given().when().get(BASE + "/virtualMachines/vm-keep-tags" + API)
                .then().statusCode(200)
                .body("tags.env", equalTo("test"));
    }

    @Test
    @DisplayName("PATCH with tags replaces them, and tags {} clears them")
    void patchWithTagsReplacesThem() {
        createVm("vm-tags");
        given().contentType("application/json").body("{\"tags\": {\"team\": \"sedai\"}}")
                .when().patch(BASE + "/virtualMachines/vm-tags" + API)
                .then().statusCode(200)
                .body("tags.team", equalTo("sedai"))
                .body("tags.env", nullValue());

        given().contentType("application/json").body("{\"tags\": {}}")
                .when().patch(BASE + "/virtualMachines/vm-tags" + API)
                .then().statusCode(200)
                .body("tags", nullValue());
    }

    @Test
    @DisplayName("PATCH to a size outside the catalog stores it as sent")
    void patchToUnknownSizeIsStoredAsSent() {
        createVm("vm-other-size");
        patchVm("vm-other-size", """
                {"properties": {"hardwareProfile": {"vmSize": "Standard_Nonsense"}}}
                """).then().statusCode(200)
                .body("properties.hardwareProfile.vmSize", equalTo("Standard_Nonsense"));

        given().when().get(BASE + "/virtualMachines/vm-other-size" + API)
                .then().statusCode(200)
                .body("properties.hardwareProfile.vmSize", equalTo("Standard_Nonsense"));
    }

    @Test
    @DisplayName("PATCH on an unknown VM is 404")
    void patchUnknownVmIs404() {
        patchVm("no-such-vm", """
                {"properties": {"hardwareProfile": {"vmSize": "Standard_Nonsense"}}}
                """).then().statusCode(404)
                .body("error.code", equalTo("ResourceNotFound"));
    }

    @Test
    @DisplayName("GET locations/{loc}/vmSizes returns every size of azure/vm-sizes.json, in its order")
    void listSizesByLocation() throws IOException {
        List<String> vendored = new ArrayList<>();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("azure/vm-sizes.json")) {
            new ObjectMapper().readTree(in).path("sizes").forEach(size -> vendored.add(size.path("name").asText()));
        }
        given().when().get("/subscriptions/" + SUB + "/providers/Microsoft.Compute/locations/eastus/vmSizes" + API)
                .then().statusCode(200)
                .body("value.name", equalTo(vendored))
                .body("value.find { it.name == 'Standard_D4s_v3' }.numberOfCores", equalTo(4))
                .body("value.find { it.name == 'Standard_D4s_v3' }.memoryInMB", equalTo(16384))
                .body("value.find { it.name == 'Standard_D2a_v4' }.resourceDiskSizeInMB", equalTo(51200))
                .body("value.find { it.name == 'Standard_D2a_v4' }.osDiskSizeInMB", equalTo(1047552));
    }

    @Test
    @DisplayName("GET virtualMachines/{vm}/vmSizes returns the catalog, 404 for an unknown VM")
    void listAvailableSizesForVm() {
        createVm("vm-sizes");
        given().when().get(BASE + "/virtualMachines/vm-sizes/vmSizes" + API)
                .then().statusCode(200)
                .body("value.find { it.name == 'Standard_B2s' }.numberOfCores", equalTo(2));

        given().when().get(BASE + "/virtualMachines/no-such-vm/vmSizes" + API)
                .then().statusCode(404)
                .body("error.code", equalTo("ResourceNotFound"));
    }

    @Test
    @DisplayName("GET locations/{loc}/usages returns regional vCPU quotas")
    void listUsagesByLocation() {
        given().when().get("/subscriptions/" + SUB + "/providers/Microsoft.Compute/locations/eastus/usages" + API)
                .then().statusCode(200)
                .body("value.find { it.name.value == 'cores' }.name.localizedValue",
                        equalTo("Total Regional vCPUs"))
                .body("value.find { it.name.value == 'cores' }.limit", equalTo(1000))
                .body("value.find { it.name.value == 'cores' }.currentValue", equalTo(0));
    }

    @Test
    @DisplayName("GET VM with $expand=instanceView includes power state running")
    void getWithInstanceViewExpand() {
        createVm("vm1");
        given().when().get(BASE + "/virtualMachines/vm1?api-version=2024-11-01&$expand=instanceView")
                .then().statusCode(200)
                .body("properties.instanceView.statuses.code", hasItem("PowerState/running"));
    }

    @Test
    @DisplayName("GET instanceView returns ProvisioningState and PowerState statuses")
    void instanceViewStatuses() {
        createVm("vm1");
        given().when().get(BASE + "/virtualMachines/vm1/instanceView" + API)
                .then().statusCode(200)
                .body("computerName", equalTo("myvm"))
                .body("statuses.code", hasItems("ProvisioningState/succeeded", "PowerState/running"));
    }

    @Test
    @DisplayName("powerOff -> stopped, start -> running, deallocate -> deallocated")
    void powerTransitions() {
        createVm("vm1");

        given().when().post(BASE + "/virtualMachines/vm1/powerOff" + API).then().statusCode(202);
        given().when().get(BASE + "/virtualMachines/vm1/instanceView" + API)
                .then().body("statuses.code", hasItem("PowerState/stopped"));

        given().when().post(BASE + "/virtualMachines/vm1/start" + API).then().statusCode(202);
        given().when().get(BASE + "/virtualMachines/vm1/instanceView" + API)
                .then().body("statuses.code", hasItem("PowerState/running"));

        given().when().post(BASE + "/virtualMachines/vm1/deallocate" + API).then().statusCode(202);
        given().when().get(BASE + "/virtualMachines/vm1/instanceView" + API)
                .then().body("statuses.code", hasItem("PowerState/deallocated"));
    }

    @Test
    @DisplayName("power action returns Azure-AsyncOperation header for SDK LRO polling")
    void powerActionEmitsAsyncHeader() {
        createVm("vm1");
        given().when().post(BASE + "/virtualMachines/vm1/restart" + API)
                .then().statusCode(202)
                .header("Azure-AsyncOperation", containsString("/operations/"));
    }

    @Test
    @DisplayName("Power action polling preserves HTTPS behind a TLS-terminating proxy")
    void powerActionPollingPreservesForwardedHttps() {
        createVm("vm1");
        Response response = given().header("X-Forwarded-Proto", "https")
                .when().post(BASE + "/virtualMachines/vm1/restart" + API);
        response.then().statusCode(202)
                .header("Azure-AsyncOperation", startsWith("https://"))
                .header("Location", equalTo(response.header("Azure-AsyncOperation") + "&monitor=true"));
    }

    @Test
    @DisplayName("List by resource group returns created VMs")
    void listByResourceGroup() {
        createVm("vm1");
        createVm("vm2");
        given().when().get(BASE + "/virtualMachines" + API)
                .then().statusCode(200)
                .body("value.name", hasItems("vm1", "vm2"));
    }

    @Test
    @DisplayName("DELETE removes the VM (then GET 404)")
    void deleteVm() {
        createVm("vm1");
        given().when().delete(BASE + "/virtualMachines/vm1" + API).then().statusCode(204);
        given().when().get(BASE + "/virtualMachines/vm1" + API).then().statusCode(404);
        // Deleting a non-existent VM is idempotent (204).
        given().when().delete(BASE + "/virtualMachines/vm1" + API).then().statusCode(204);
    }

    @Test
    @DisplayName("Network interface stub synthesizes a private IP and Succeeded state")
    void networkInterfaceStub() {
        String nicPath = "/subscriptions/" + SUB + "/resourceGroups/" + RG
                + "/providers/Microsoft.Network/networkInterfaces/myvm-nic";
        given().contentType("application/json")
                .body("""
                    {"location":"eastus","properties":{"ipConfigurations":[
                      {"name":"ipconfig1","properties":{"subnet":{"id":"/subscriptions/x/.../subnets/default"}}}
                    ]}}
                    """)
                .when().put(nicPath + API)
                .then().statusCode(200)
                .body("properties.provisioningState", equalTo("Succeeded"))
                .body("properties.ipConfigurations[0].properties.privateIPAddress", not(emptyOrNullString()));
    }

    @Test
    @DisplayName("VMs appear in the resource-group and subscription /resources indexes")
    void vmAppearsInResourceIndexes() {
        createVm("vm-idx");
        given().when().get("/subscriptions/" + SUB + "/resourceGroups/" + RG + "/resources" + API)
                .then().statusCode(200)
                .body("value.find { it.name == 'vm-idx' }.type",
                        equalTo("Microsoft.Compute/virtualMachines"));

        given().when().get("/subscriptions/" + SUB + "/resources?api-version=2021-04-01")
                .then().statusCode(200)
                .body("value.find { it.name == 'vm-idx' }.type", equalTo("Microsoft.Compute/virtualMachines"));
    }

    @Test
    @DisplayName("Type and resourceGroups segments match in any case")
    void typeAndResourceGroupSegmentsMatchInAnyCase() {
        String lowered = "/subscriptions/" + SUB + "/resourcegroups/" + RG + "/providers/Microsoft.Compute";
        given().contentType("application/json").body(CREATE_BODY)
                .when().put(lowered + "/virtualmachines/vm-lower" + API)
                .then().statusCode(201)
                .body("name", equalTo("vm-lower"))
                .body("type", equalTo("Microsoft.Compute/virtualMachines"));
        given().contentType("application/json").body(CREATE_BODY)
                .when().put("/subscriptions/" + SUB + "/resourceGroups/other-rg/providers/Microsoft.Compute"
                        + "/virtualMachines/vm-other" + API)
                .then().statusCode(201);

        given().when().get(BASE + "/virtualMachines/vm-lower" + API)
                .then().statusCode(200)
                .body("name", equalTo("vm-lower"));
        given().when().get(lowered + "/virtualmachines" + API)
                .then().statusCode(200)
                .body("value", hasSize(1))
                .body("value[0].name", equalTo("vm-lower"));
    }

    @Test
    @DisplayName("Scale set lists answer an empty collection at subscription and resource-group scope")
    void scaleSetListsAreEmpty() {
        given().when().get("/subscriptions/" + SUB + "/providers/Microsoft.Compute/virtualMachineScaleSets" + API)
                .then().statusCode(200)
                .body("value", empty());
        given().when().get(BASE + "/virtualMachineScaleSets" + API)
                .then().statusCode(200)
                .body("value", empty());
    }

    @Test
    @DisplayName("A VM's management locks list is empty, not claimed by the Compute handler")
    void vmManagementLocksListIsEmpty() {
        createVm("vm-locks");
        given().when().get(BASE + "/virtualMachines/vm-locks/providers/Microsoft.Authorization/locks"
                        + "?api-version=2016-09-01")
                .then().statusCode(200)
                .body("value", empty());
        // The Java SDK's lock client joins the trailing-slash ARM endpoint to /subscriptions: a double leading slash.
        given().urlEncodingEnabled(false).when().get("//subscriptions/" + SUB + "/resourceGroups/" + RG
                        + "/providers/Microsoft.Compute/virtualMachines/vm-locks/providers/Microsoft.Authorization/locks"
                        + "?api-version=2016-09-01")
                .then().statusCode(200)
                .body("value", empty());
        // The Azure SDK's listAtResourceLevel leaves an empty parentResourcePath, so its URL has a double slash.
        given().when().get("/subscriptions/" + SUB + "/resourcegroups/" + RG
                        + "/providers/Microsoft.Compute//virtualMachines/vm-locks/providers/Microsoft.Authorization/locks"
                        + "?api-version=2016-09-01")
                .then().statusCode(200)
                .body("value", empty());
    }

    @Test
    @DisplayName("Management locks list is empty at resource-group and subscription scope")
    void scopeManagementLocksListIsEmpty() {
        given().when().get("/subscriptions/" + SUB + "/resourcegroups/" + RG
                        + "/providers/Microsoft.Authorization/locks?api-version=2016-09-01")
                .then().statusCode(200)
                .body("value", empty());
        given().when().get("/subscriptions/" + SUB + "/providers/Microsoft.Authorization/locks?api-version=2016-09-01")
                .then().statusCode(200)
                .body("value", empty());
    }
}
