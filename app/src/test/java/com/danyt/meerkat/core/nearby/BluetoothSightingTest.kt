package com.danyt.meerkat.core.nearby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothSightingTest {

    private fun heard(kind: BluetoothKind, guessed: Boolean = false, address: BluetoothAddressType? = null) =
        BluetoothSighting(
            address = "AA:BB:CC:DD:EE:FF",
            name = null,
            dbm = -60,
            kind = kind,
            seenAt = 0,
            addressType = address,
            kindGuessed = guessed,
        )

    private val lowEnergy = heard(BluetoothKind.LowEnergy, address = BluetoothAddressType.Random)
    private val classic = heard(BluetoothKind.Classic, address = BluetoothAddressType.Public)
    private val guess = heard(BluetoothKind.Classic, guessed = true)

    @Test
    fun `heard both ways means both kinds`() {
        assertEquals(BluetoothKind.Dual, lowEnergy.merge(classic).kind)
        assertEquals(BluetoothKind.Dual, classic.merge(lowEnergy).merge(classic).kind)
        assertEquals(BluetoothKind.Classic, classic.merge(classic).kind)
    }

    @Test
    fun `a guess gives way to what is known, in any order`() {
        for (merged in listOf(lowEnergy.merge(guess), guess.merge(lowEnergy), guess.merge(guess).merge(lowEnergy))) {
            assertEquals(BluetoothKind.LowEnergy, merged.kind)
            assertEquals(BluetoothAddressType.Random, merged.addressType)
            assertFalse(merged.kindGuessed)
        }
        assertEquals(BluetoothKind.Dual, guess.merge(lowEnergy).merge(classic).kind)
    }

    @Test
    fun `a guess stays one while there is nothing else`() {
        assertEquals(BluetoothKind.Classic, guess.merge(guess).kind)
        assertTrue(guess.merge(guess).kindGuessed)
    }
}
