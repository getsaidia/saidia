// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * A step that would pay, in any app: Saidia stops before it and leaves the screen as it is, so
 * the person can finish (from their Chowdeck food-order run: calm and clear, "it's best you carry on from here"). Banking apps stop a task already
 * (PrivateScreens.Reason.MoneyApp); this is the checkout inside a shop, a food app, a ride app.
 *
 * From the screen only, in Valet's code, whatever the model says:
 * - A tap (or Enter) on a pay button: its label starts with a pay word ([PAY]: "Pay", "Place
 *   order", "Checkout", "Proceed to payment", "Top up", a few other languages) and a price or a
 *   total shows on the screen or in the label ([price]: any currency sign or three-letter code
 *   beside a number, so no country is baked in).
 * - Anything typed into, or any button pressed on a screen with, a card number, CVV, expiry or
 *   PIN field ([CARD_FIELD]).
 * Other paying words with no price ("Subscribe", "Upgrade") still wait for the person's OK
 * ([RiskCheck]).
 */
object PaymentStep {

    /** The task's last line. */
    const val LINE = "I've stopped here because the next step needs a payment. You can carry on from here."

    /** The action's result, which ends the task with [LINE] (brain/TaskLoop). */
    const val RESULT = "stopped: the next step needs a payment"

    /** Starts of a pay button's label, as whole words. A few languages where it's cheap. */
    private val PAY = Regex(
        "^(pay|pay now|place (your )?order|order now|checkout|check out|proceed to (payment|checkout|pay)|continue to (payment|checkout)|" +
            "confirm (and pay|payment|purchase|order)|complete (purchase|order|payment)|buy now|buy|purchase|top up|fund wallet|make payment|" +
            "payer|commander|pagar|comprar|finalizar compra|bezahlen|jetzt kaufen|kaufen|paga|acquista|lipa)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** A price: a currency sign or a three-letter code beside a number ("₦4,500", "$12.99", "KES 300", "12,50 €"). */
    private val PRICE = Regex("(\\p{Sc}\\s?\\d)|(\\d[\\d.,]*\\s?\\p{Sc})|(\\b[A-Z]{3}\\s?\\d[\\d.,]*\\b)")
    /** Words that say a sum to pay is shown: "Total", "Subtotal", "Amount due", "To pay". */
    private val TOTAL = Regex("\\b(total|subtotal|amount( due)?|to pay|grand total|order summary)\\b", RegexOption.IGNORE_CASE)
    /** A field for a card or a payment PIN. Not "OTP" alone: sign-ins use it too. */
    private val CARD_FIELD = Regex("\\b(card number|card no|cvv|cvc|cvv2|security code|expiry|expiration|mm\\s?/\\s?yy|card pin|pin)\\b", RegexOption.IGNORE_CASE)
    private val FIELDS = setOf("text field", "password field")
    private val NEVER = setOf("switch", "toggle", "checkbox", "radio", "slider", "list", "progress bar")

    fun price(text: String): Boolean = PRICE.containsMatchIn(text)

    /** Whether [screen] shows a price or a total, anywhere. */
    private fun showsSum(screen: ScreenText) = screen.elements.any { price(it.label) || TOTAL.containsMatchIn(it.label) }

    private fun cardField(e: ScreenElement) = e.kind in FIELDS && CARD_FIELD.containsMatchIn(e.label)

    /** Whether [action] on [screen] is a payment step: then Saidia stops before it. */
    fun stops(action: Action, screen: ScreenText?): Boolean {
        if (screen == null) return false
        val target = when (action) {
            is Action.Tap -> screen.element(action.element)
            is Action.LongPress -> screen.element(action.element)
            is Action.Type -> screen.element(action.element)
            is Action.Submit -> action.element?.let { screen.element(it) }
                ?: screen.elements.firstOrNull { it.kind in FIELDS && "focused" in it.states }
            is Action.FindAndTap -> return PAY.containsMatchIn(action.text.trim()) && (price(action.text) || showsSum(screen))
            else -> return false
        } ?: return false
        if (cardField(target)) return true
        if (action is Action.Type) return false
        if (target.kind in NEVER) return false
        // A screen asking for a card: any button on it would go on to pay.
        if (target.kind !in FIELDS && screen.elements.any(::cardField)) return true
        val label = target.label.trim()
        return RiskCheck.names(target).any { PAY.containsMatchIn(it.trim()) } && (price(label) || showsSum(screen))
    }
}
