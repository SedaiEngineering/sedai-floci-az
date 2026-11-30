package io.floci.az.services.vm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The VM size catalog served by {@code locations/{loc}/vmSizes} and {@code virtualMachines/{vm}/vmSizes}, and the
 * regional vCPU quotas served by {@code locations/{loc}/usages}.
 *
 * <p>The sizes in {@code azure/vm-sizes.json} are real Azure's answer to {@code GET locations/westus/vmSizes},
 * taken from the az CLI's test recording {@code test_vm_size_list.yaml}. Every location, whatever its name, offers
 * that same list. Only the regional totals are reported, with limits set high enough never to block a test and
 * usage always 0; a client that looks for a per-family quota finds none.
 */
final class VmSizeCatalog {

    private static final String VM_SIZES_RESOURCE = "azure/vm-sizes.json";
    private static final long VCPU_QUOTA_LIMIT = 1000;
    private static final long VM_COUNT_QUOTA_LIMIT = 25_000;

    private record VmSize(String name, int numberOfCores, int osDiskSizeInMB, int resourceDiskSizeInMB,
                          int memoryInMB, int maxDataDiskCount) {

        Map<String, Object> toArm() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("name", name);
            out.put("numberOfCores", numberOfCores);
            out.put("osDiskSizeInMB", osDiskSizeInMB);
            out.put("resourceDiskSizeInMB", resourceDiskSizeInMB);
            out.put("memoryInMB", memoryInMB);
            out.put("maxDataDiskCount", maxDataDiskCount);
            return out;
        }
    }

    private record Quota(String name, String localizedName, long limit) {

        Map<String, Object> toArm() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("currentValue", 0);
            out.put("limit", limit);
            out.put("name", Map.of("value", name, "localizedValue", localizedName));
            out.put("unit", "Count");
            return out;
        }
    }

    private static final List<VmSize> SIZES = sizes();

    private static final List<Quota> QUOTAS = List.of(
            new Quota("cores", "Total Regional vCPUs", VCPU_QUOTA_LIMIT),
            new Quota("virtualMachines", "Virtual Machines", VM_COUNT_QUOTA_LIMIT));

    private VmSizeCatalog() {
    }

    static Map<String, Object> sizesBody() {
        return Map.of("value", SIZES.stream().map(VmSize::toArm).toList());
    }

    static Map<String, Object> usagesBody() {
        return Map.of("value", QUOTAS.stream().map(Quota::toArm).toList());
    }

    private static List<VmSize> sizes() {
        try (InputStream in = VmSizeCatalog.class.getClassLoader().getResourceAsStream(VM_SIZES_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + VM_SIZES_RESOURCE);
            }
            List<VmSize> sizes = new ArrayList<>();
            for (JsonNode size : new ObjectMapper().readTree(in).path("sizes")) {
                sizes.add(new VmSize(size.path("name").asText(), size.path("numberOfCores").asInt(),
                        size.path("osDiskSizeInMB").asInt(), size.path("resourceDiskSizeInMB").asInt(),
                        size.path("memoryInMB").asInt(), size.path("maxDataDiskCount").asInt()));
            }
            return List.copyOf(sizes);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + VM_SIZES_RESOURCE, e);
        }
    }
}
