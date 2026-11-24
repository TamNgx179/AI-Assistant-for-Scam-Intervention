package com.scamintervention.platform.features.notification;

import jakarta.validation.Valid;

import com.scamintervention.platform.common.security.CurrentUser;
import com.scamintervention.platform.features.notification.dto.RegisterDeviceRequest;
import com.scamintervention.platform.features.notification.dto.UnregisterDeviceRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** {@code /v1/devices}: the caller's push-enabled installs (USER and REVIEWER). */
@RestController
@Profile("api")
@RequestMapping("/v1/devices")
@PreAuthorize("hasAnyRole('USER', 'REVIEWER')")
class DeviceController {

    private final DeviceService devices;

    DeviceController(DeviceService devices) {
        this.devices = devices;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void register(@Valid @RequestBody RegisterDeviceRequest request, CurrentUser user) {
        devices.register(user.id(), request.token(), request.platform());
    }

    /** Called by the app on sign-out. Always 204: says nothing about tokens that are not the caller's. */
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unregister(@Valid @RequestBody UnregisterDeviceRequest request, CurrentUser user) {
        devices.unregister(user.id(), request.token());
    }

    /** Sends the TEST notice to the caller's own devices. */
    @PostMapping("/test")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void test(CurrentUser user) {
        devices.sendTest(user.id());
    }
}
