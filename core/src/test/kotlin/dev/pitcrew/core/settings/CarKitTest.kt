package dev.pitcrew.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarKitTest {
    private val handsfree = CarKit.MINOR_HANDSFREE
    private val carAudio = CarKit.MINOR_CAR_AUDIO
    private val headphones = 0x0418
    private val wearableHeadset = 0x0404

    @Test
    fun aHandsFreeOrCarAudioDeviceIsACarKit() {
        assertTrue(CarKit.isCarKit(handsfree, "SYNC"))
        assertTrue(CarKit.isCarKit(carAudio, "Honda HFT"))
        assertTrue(CarKit.isCarKit(carAudio, null))
        assertTrue(CarKit.isCarKit(handsfree, "BT-1234"))
    }

    @Test
    fun earbudsAreNotEvenWhenTheyClaimToBeHandsFree() {
        assertFalse(CarKit.isCarKit(handsfree, "Airdopes 219"))
        assertFalse(CarKit.isCarKit(handsfree, "Airdopes 141"))
        assertFalse(CarKit.isCarKit(wearableHeadset, "Airdopes 170"))
        assertFalse(CarKit.isCarKit(headphones, "Sony WH-1000XM5"))
        assertFalse(CarKit.isCarKit(handsfree, "Pixel Buds Pro"))
        assertFalse(CarKit.isCarKit(handsfree, "AirPods Pro"))
        assertFalse(CarKit.isCarKit(handsfree, "JBL Flip Speaker"))
    }

    @Test
    fun theUsersCarIsRecognisedByNameWhenTheClassIsUnknown() {
        assertTrue(CarKit.isCarKit(null, "Grand I10 Sportz"))
        assertTrue(CarKit.isCarKit(null, "My Car"))
        assertTrue(CarKit.isCarKit(null, "Mazda Connect"))
        assertTrue(CarKit.isCarKit(null, "Toyota Camry"))
        assertTrue(CarKit.isCarKit(0x0000, "MyCar-1234"))
    }

    @Test
    fun anUnknownDeviceWithAnOrdinaryClassIsNotACarKit() {
        assertFalse(CarKit.isCarKit(headphones, "XYZ-100"))
        assertFalse(CarKit.isCarKit(null, "Carl's speaker"))
        assertFalse(CarKit.isCarKit(null, null))
        assertFalse(CarKit.isCarKit(null, ""))
    }

    @Test
    fun aDeviceOutsideAudioVideoIsNotACarKitByClassAlone() {
        // 0x0408 in the minor bits but another major class: not an audio device.
        assertFalse(CarKit.isCarKit(0x0208, "Gadget"))
    }

    @Test
    fun describeSaysWhy() {
        assertEquals("class 0x0408 -> car kit", CarKit.describe(handsfree, "SYNC"))
        assertEquals("class unknown -> not a car kit", CarKit.describe(null, "Airdopes 219"))
    }
}
