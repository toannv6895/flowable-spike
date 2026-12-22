package com.example.spike.masterdata.api;

import java.util.List;

import com.example.spike.masterdata.application.MasterDataService;
import com.example.spike.masterdata.domain.MasterDataCollection;
import com.example.spike.masterdata.domain.ErrorCodes;
import com.example.spike.masterdata.domain.MasterDataDefaults;
import com.example.spike.masterdata.domain.MasterDataException;
import com.example.spike.serviceregistry.application.ManagementAccessControl;
import com.example.spike.serviceregistry.api.ApiHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Master Data API: import, sorted items, autocomplete for form components, favorites. */
@RestController
@RequestMapping(ApiPaths.BASE)
public class MasterDataController {

    private final MasterDataService service;
    private final ManagementAccessControl accessControl;

    public MasterDataController(MasterDataService service,
                                ManagementAccessControl accessControl) {
        this.service = service;
        this.accessControl = accessControl;
    }

    private ManagementAccessControl.Identity requireDesign(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireDesign(identity, () -> new MasterDataException(
                ErrorCodes.FORBIDDEN, 403, "Permission access-design is required"));
        return identity;
    }

    @GetMapping(ApiPaths.COLLECTIONS)
    public List<MasterDataCollection> list(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                           @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                           @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        return service.list(accessControl.tenantForRead(identity, tenant, MasterDataDefaults.DEFAULT_TENANT));
    }

    @GetMapping(ApiPaths.COLLECTION)
    public MasterDataCollection get(@PathVariable String key,
                                    @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                    @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                    @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        return service.getRequired(
                accessControl.tenantForRead(identity, tenant, MasterDataDefaults.DEFAULT_TENANT), key);
    }

    @PostMapping(ApiPaths.IMPORT)
    public MasterDataCollection importCollection(
            @RequestParam(defaultValue = MasterDataDefaults.IMPORT_REPLACE) String mode,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody MasterDataCollection collection) {
        var identity = requireDesign(user, tenant, groups);
        return service.importCollection(collection.withTenant(accessControl.tenantForWrite(
                identity, collection.tenantId(), MasterDataDefaults.DEFAULT_TENANT)), mode);
    }

    @GetMapping(ApiPaths.ITEMS)
    public List<MasterDataCollection.Item> items(@PathVariable String key,
                                                 @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        return service.items(tenant, key);
    }

    @GetMapping(ApiPaths.AUTOCOMPLETE)
    public List<MasterDataCollection.Item> autocomplete(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "20") int limit) {
        return service.autocomplete(tenant, key, q, limit);
    }

    @PostMapping(ApiPaths.FAVORITE)
    public MasterDataCollection toggleFavorite(@PathVariable String key, @PathVariable String itemId,
                                               @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        return service.toggleFavorite(tenant, key, itemId);
    }

    @DeleteMapping(ApiPaths.COLLECTION)
    public ResponseEntity<Void> delete(@PathVariable String key,
                                       @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                       @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                       @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        service.delete(accessControl.tenantForRead(identity, tenant, MasterDataDefaults.DEFAULT_TENANT), key);
        return ResponseEntity.noContent().build();
    }
}
