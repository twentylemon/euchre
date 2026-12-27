# euchre

cs886 multiagent systems project


Several trick taking euchre strategies. From simple strategies to complex to how I generally
play and how they fair against each other directly.

## Rules for people

These rules are simple enough to use at a table, and were tuned by playing them against other strategies over many simulated games. Using both sets, a team beats the paper's PartnerHighLow with its original calling (always pass, and name a fixed suit when stuck) in about 94% of games. The calling rules alone win 89%, and the card-play rules alone win 68%.

They assume that a stuck dealer must name trump, and that ordering up your partner means going alone.

### Calling trump

Count your hand for the suit you'd call:

| card | worth |
| --- | ---: |
| right bower | 1 |
| left bower | 0.87 |
| ace of trump | 0.75 |
| king of trump | 0.64 |
| queen of trump | 0.55 |
| ten of trump | 0.46 |
| nine of trump | 0.38 |
| each off-suit ace | 0.6 |
| each suit you have none of, if you have any trump | 0.2 |

Then bid if you have enough:

| when | bid with |
| --- | --- |
| you're the dealer, picking up the card | 2.0, counting your hand after the discard |
| your partner is the dealer | 2.5, going alone |
| the other team deals | 2.5, but only to go alone. Subtract the turned-up card's worth from your count, since they get it |
| second round | 2.0. Add 0.25 for the suit of the same colour as the card that was turned down |
| stuck as the dealer | anything: name your best suit |

- **Going alone:** go alone on any call with 2.75 or more.
- **From 8 points:** don't go alone, because taking all five tricks with your partner already wins the game. The exception is ordering up your partner, where you have to.
- **At 9 points:** bid with 0.5 less, unless the other team has 8. This doesn't apply to ordering up your partner.
- **Discarding as the dealer:** throw away a lone off-suit card that isn't an ace, or else your lowest off-suit card that isn't an ace.

For example, with hearts as trump in the second round, J♥ T♥ A♣ Q♣ 9♠ counts 1 + 0.46 + 0.6 + 0.2 (no diamonds) = 2.26, which is enough to call but not to go alone.

### Playing your cards

When you lead:

1. If your team called trump, lead your highest trump if you have a bower or at least two trumps.
2. Otherwise lead an off-suit ace, from your shortest suit. Without one, lead your highest off-suit card. Don't lead trump unless it's all you have.

When you follow:

3. If your partner is winning, play your lowest card. But if someone still has to play after you, play an off-suit ace that would win.
4. If you can win the trick, use your lowest winning card when you're ruffing or playing last, and your highest otherwise.
5. If you can't win, throw your lowest card. If you have a trump to ruff with, first get rid of a lone off-suit card that isn't an ace.

Leading trump only when your team called it, and winning cheaply, matter most. The ace in rule 3 and the lone card in rule 5 are worth very little.

In the code these are `RuleBidder.improved` and `RulePlayer`.
