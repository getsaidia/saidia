// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up screens: a food app's basket, a shop's checkout, a card form, and ordinary screens. */
class PaymentStepTest {

    private fun screen(vararg labels: Pair<String, String>, states: Map<Int, List<String>> = emptyMap()) = ScreenText(
        "",
        labels.mapIndexed { i, (kind, label) ->
            val box = Box(0, 100 * i, 1080, 100 * i + 100)
            ScreenElement(i + 1, kind, label, states[i + 1].orEmpty(), box, ScreenNode(className = "View", box = box))
        },
    )

    @Test
    fun `a pay button with a total on screen stops the task`() {
        val basket = screen("text" to "Your order", "text" to "Rice and beans x1", "text" to "Subtotal", "text" to "₦4,500",
            "button" to "Place order")
        assertTrue(PaymentStep.stops(Action.Tap(5), basket))
        assertTrue(PaymentStep.stops(Action.Tap(2), screen("text" to "Total $12.99", "button" to "Checkout")))
        assertTrue(PaymentStep.stops(Action.Tap(2), screen("text" to "Ride to the airport", "button" to "Pay KES 850")))
        assertTrue(PaymentStep.stops(Action.Tap(2), screen("text" to "Amount due", "button" to "Proceed to payment")))
        assertTrue(PaymentStep.stops(Action.Tap(2), screen("text" to "12,50 €", "button" to "Bezahlen")))
        assertTrue(PaymentStep.stops(Action.Tap(2), screen("text" to "Wallet balance ₦200", "button" to "Top up")))
        assertTrue(PaymentStep.stops(Action.FindAndTap("Place order"), basket))
    }

    @Test
    fun `a card or PIN form stops the task, typing in it or pressing on`() {
        val card = screen("text field" to "Card number", "text field" to "MM/YY", "password field" to "CVV", "button" to "Continue")
        assertTrue(PaymentStep.stops(Action.Type(1, "4111"), card))
        assertTrue(PaymentStep.stops(Action.Type(3, "123"), card))
        assertTrue(PaymentStep.stops(Action.Tap(4), card))
        assertTrue(PaymentStep.stops(Action.Submit(3), card))
        assertTrue(PaymentStep.stops(Action.Type(1, "1234"), screen("password field" to "Enter your PIN", "button" to "Confirm")))
    }

    @Test
    fun `browsing, adding to the basket and ordinary screens go on`() {
        val menu = screen("text" to "Jollof rice", "text" to "₦3,000", "button" to "Add to cart", "button" to "View basket")
        assertFalse(PaymentStep.stops(Action.Tap(3), menu))
        assertFalse(PaymentStep.stops(Action.Tap(4), menu))
        // A pay word with no price anywhere: RiskCheck's OK card, not a stop.
        assertFalse(PaymentStep.stops(Action.Tap(1), screen("button" to "Subscribe")))
        assertFalse(PaymentStep.stops(Action.Tap(1), screen("button" to "Buy", "text" to "Free")))
        // A search box, a sign-in code, a switch.
        assertFalse(PaymentStep.stops(Action.Type(1, "item7"), screen("text field" to "Search restaurants", "text" to "₦500 off")))
        assertFalse(PaymentStep.stops(Action.Type(1, "123456"), screen("text field" to "Enter the OTP we sent", "button" to "Verify")))
        assertFalse(PaymentStep.stops(Action.Tap(1), screen("switch" to "Pay with wallet", "text" to "Total ₦4,500")))
        assertFalse(PaymentStep.stops(Action.Scroll(Direction.Down), screen("text" to "Total ₦4,500", "button" to "Pay now")))
        // "Payment methods" in settings isn't a pay button.
        assertFalse(PaymentStep.stops(Action.Tap(1), screen("item" to "Payment methods", "text" to "Total spent ₦9,000")))
    }

    @Test
    fun `prices are any currency sign or three-letter code beside a number`() {
        for (p in listOf("₦4,500", "$12.99", "£5", "€ 20", "12,50 €", "₹199", "KES 300", "USD 15.00", "R 120".replace("R ", "ZAR "))) assertTrue(p, PaymentStep.price(p))
        for (p in listOf("Step 3", "Order #4512", "Rice and beans", "10:30", "4.5 stars")) assertFalse(p, PaymentStep.price(p))
    }

    @Test
    fun `the payment ending's words`() {
        assertEquals("I've stopped here because the next step needs a payment. You can carry on from here.", PaymentStep.LINE)
    }
}
