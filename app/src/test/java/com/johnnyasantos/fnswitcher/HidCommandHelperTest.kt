package com.johnnyasantos.fnswitcher

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for HidCommandHelper focusing on command construction.
 *
 * The working format (verified on physical hardware) is a 7-byte buffer
 * INCLUDING the report ID (0x10) as the first byte, with wValue=0x0210.
 *
 * Note: Tests that would require mocking Android's UsbDevice/UsbInterface are
 * omitted here because Mockito dependency resolution fails in this environment
 * (Gradle 8.13 metadata parsing issue). The interface-selection and USB-send logic
 * is verified via code review against the reference implementation.
 */
class HidCommandHelperTest {

    // --- Reference command bytes (from reference/fn_key_k400_for_logitech/disable.py) ---
    // Full 7-byte report: {report_id=0x10, ...}
    // This is what works on Android — 7-byte buffer WITH report ID,
    // wValue=0x0210 (report type 2, report ID 0x10).
    private val FULL_FKEYS_REPORT = byteArrayOf(0x10, 0x01, 0x09, 0x19, 0x00, 0x00, 0x00)
    private val FULL_MEDIA_REPORT = byteArrayOf(0x10, 0x01, 0x09, 0x18, 0x01, 0x00, 0x00)

    // ====================================================================
    //  Command payload construction
    // ====================================================================

    @Test
    fun getCommand_fnLockEnabled_returnsFkeysDefaultPayload() {
        val cmd = HidCommandHelper.getCommand(fnLockEnabled = true)
        assertArrayEquals(FULL_FKEYS_REPORT, cmd)
    }

    @Test
    fun getCommand_fnLockDisabled_returnsMediaDefaultPayload() {
        val cmd = HidCommandHelper.getCommand(fnLockEnabled = false)
        assertArrayEquals(FULL_MEDIA_REPORT, cmd)
    }

    @Test
    fun commandPayloads_areSevenBytes_withReportId() {
        // Working format: 7 bytes INCLUDING report ID as first byte.
        // The report ID is ALSO encoded in wValue=0x0210.
        assertEquals("Payload must be 7 bytes", 7, HidCommandHelper.getCommand(true).size)
        assertEquals("Payload must be 7 bytes", 7, HidCommandHelper.getCommand(false).size)
    }

    @Test
    fun commandPayloads_startWithReportId() {
        // The report ID (0x10) MUST be the first byte of the payload.
        assertEquals("Payload should start with report ID 0x10", 0x10.toByte(), HidCommandHelper.getCommand(true)[0])
        assertEquals("Payload should start with report ID 0x10", 0x10.toByte(), HidCommandHelper.getCommand(false)[0])
    }

    @Test
    fun fkeysPayload_matchesFullReference() {
        assertArrayEquals("Payload must match full 7-byte reference", FULL_FKEYS_REPORT, HidCommandHelper.getCommand(true))
    }

    @Test
    fun mediaPayload_matchesFullReference() {
        assertArrayEquals("Payload must match full 7-byte reference", FULL_MEDIA_REPORT, HidCommandHelper.getCommand(false))
    }

    @Test
    fun fkeysAndMediaPayloads_differOnlyAtPositions3and4() {
        // With report ID prefix, differences shift: byte[3]=0x19/0x18, byte[4]=0x00/0x01
        val fkeys = HidCommandHelper.getCommand(true)
        val media = HidCommandHelper.getCommand(false)

        // Same prefix {0x10, 0x01, 0x09}
        assertEquals(0x10.toByte(), fkeys[0])
        assertEquals(0x10.toByte(), media[0])
        assertEquals(0x01.toByte(), fkeys[1])
        assertEquals(0x01.toByte(), media[1])
        assertEquals(0x09.toByte(), fkeys[2])
        assertEquals(0x09.toByte(), media[2])

        // Different at byte 3-4
        assertEquals(0x19.toByte(), fkeys[3])
        assertEquals(0x00.toByte(), fkeys[4])
        assertEquals(0x18.toByte(), media[3])
        assertEquals(0x01.toByte(), media[4])

        // Same suffix {0x00, 0x00}
        assertEquals(0x00.toByte(), fkeys[5])
        assertEquals(0x00.toByte(), media[5])
        assertEquals(0x00.toByte(), fkeys[6])
        assertEquals(0x00.toByte(), media[6])
    }

    @Test
    fun getCommand_isDeterministic() {
        // Same input should always produce same output (no randomness/state).
        assertArrayEquals(HidCommandHelper.getCommand(true), HidCommandHelper.getCommand(true))
        assertArrayEquals(HidCommandHelper.getCommand(false), HidCommandHelper.getCommand(false))
        // Different inputs produce different outputs.
        assertFalse(
            "Different fnLock states must produce different commands",
            HidCommandHelper.getCommand(true).contentEquals(HidCommandHelper.getCommand(false))
        )
    }

    // ====================================================================
    //  Control transfer parameters
    // ====================================================================

    @Test
    fun controlTransferParameters_matchUsbHidSpec() {
        // Per USB HID spec SET_REPORT and the reference C implementation:
        // requestType = 0x21 = HOST→DEVICE (0x00) | CLASS (0x20) | INTERFACE (0x01)
        // request     = 0x09 = SET_REPORT
        // wValue      = (reportType=2 << 8) | reportID=0x10 = 0x0210
        assertEquals("requestType should be 0x21", 0x21, HidCommandHelper.REQUEST_TYPE)
        assertEquals("request should be 0x09 (SET_REPORT)", 0x09, HidCommandHelper.REQUEST_SET_REPORT)
        assertEquals("wValue should be 0x0210", 0x0210, HidCommandHelper.W_VALUE)
        assertEquals("timeout should be 5000ms", 5000, HidCommandHelper.TIMEOUT_MS)
    }

    @Test
    fun wValue_encodesReportIdAndType() {
        // wValue high byte = report type (2 = Feature report)
        // wValue low byte  = report ID (0x10)
        val wValue = HidCommandHelper.W_VALUE
        assertEquals("Report type in high byte", 0x02, (wValue shr 8) and 0xFF)
        assertEquals("Report ID in low byte", 0x10, wValue and 0xFF)
    }

    // ====================================================================
    //  Device identification constants
    // ====================================================================

    @Test
    fun vendorId_isLogitech() {
        // Logitech vendor ID is 0x046d per USB-IF
        assertEquals(0x046d, HidCommandHelper.K400P_VENDOR_ID)
    }

    @Test
    fun productId_isK400Plus() {
        // Logitech K400 Plus PID is 0xc52b
        assertEquals(0xc52b, HidCommandHelper.K400P_PRODUCT_ID)
    }

    // ====================================================================
    //  Known limitations documented
    // ====================================================================

    // The following behaviors are verified by code review, not automated tests:
    //
    // 1. isK400Plus() — checks device.vendorId == 0x046d && productId == 0xc52b
    //    Testable only with mocked UsbDevice (requires Mockito, unavailable here).
    //
    // 2. findTargetInterface() — selects interface with class=3, subclass=0, protocol=0.
    //    Matches AGENTS.md spec: the vendor-command HID interface on K400+.
    //
    // 3. sendFnLockCommand() — claims interface, sends controlTransfer, releases.
    //    Verified against Android UsbDeviceConnection.controlTransfer() docs.
    //
    // The mocking library (Mockito) cannot be resolved by Gradle 8.13 in this
    // environment: POMs download successfully from Maven Central but metadata
    // resolution fails with "Could not find org.mockito:core:<version>".
}
