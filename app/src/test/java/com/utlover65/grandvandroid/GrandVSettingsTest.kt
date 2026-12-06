package com.utlover65.grandvandroid

import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class GrandVSettingsTest {
    @Test fun deviceDefaultsAreValid() {
        assertNull(GrandVSettings().validate())
    }

    @Test fun publicProxyRequiresHttpsOrigin() {
        assertNotNull(GrandVSettings(audience = "external").validate())
        assertNotNull(GrandVSettings(audience = "external", publicOrigin = "https://host.example:0").validate())
        assertNotNull(GrandVSettings(audience = "external", publicOrigin = "https://host.example:65536").validate())
        assertNull(GrandVSettings(audience = "external", publicOrigin = "https://host.example").validate())
    }

    @Test fun quickTunnelCanOmitConfiguredOrigin() {
        assertNull(GrandVSettings(audience = "external", quickTunnel = true).validate())
        assertNotNull(GrandVSettings(audience = "device", quickTunnel = true).validate())
    }

    @Test fun directTlsRequiresImportedPasswordAndCannotUseQuickTunnel() {
        assertNotNull(GrandVSettings(audience = "external", publicOrigin = "https://host.example", directHttps = true).validate())
        assertNotNull(GrandVSettings(audience = "external", publicOrigin = "https://host.example", directHttps = true, encryptedTlsPassword = "encrypted", quickTunnel = true).validate())
        assertNull(GrandVSettings(audience = "external", publicOrigin = "https://host.example", directHttps = true, encryptedTlsPassword = "encrypted").validate())
    }

    @Test fun portAndResourceLimitsAreValidated() {
        assertNotNull(GrandVSettings(port = 80).validate())
        assertNotNull(GrandVSettings(port = 0).validate())
        assertNotNull(GrandVSettings(audience = "lan", port = 65535).validate())
        assertNotNull(GrandVSettings(maxClients = -1).validate())
        assertNotNull(GrandVSettings(maxConnections = 10001).validate())
        assertNotNull(GrandVSettings(speedMiB = Double.NaN).validate())
    }

    @Test fun accessCodeMustBePrintableAsciiOfAllowedLength() {
        assertNotNull(GrandVSettings(multiplayer = true, accessCode = "abc").validate())
        assertNotNull(GrandVSettings(accessCode = "abcd\n").validate())
        assertNull(GrandVSettings(multiplayer = true, accessCode = "abcd").validate())
    }
}
