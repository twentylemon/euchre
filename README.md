# euchre

cs886 multiagent systems project


Several trick taking euchre strategies. From simple strategies to complex to how I generally
play and how they fair against each other directly.

## How to play well

These are the best rules we found that are simple enough to remember at a table. They came from simulating many games of euchre.

### The game and its terms

Euchre is played by two teams of two, with partners sitting across from each other. The deck has 24 cards, the nine to the ace of each suit. Everyone is dealt five cards, and one more card, the **up card**, is turned face up. A hand is five **tricks**: everyone plays one card, the best card wins the trick, and its player leads the next one. The player to the dealer's left leads first. The first team to 10 points wins the game.

- **Trump:** the suit that beats all the others for this hand.
- **Right bower:** the jack of trump, the highest card.
- **Left bower:** the other jack of the same colour, the second highest card. It counts as a trump, not as its printed suit. The rest of the trump suit follows in order: ace, king, queen, ten, nine.
- **Off-suit:** any card that isn't trump. Aces are high.
- **Following suit:** you must play the suit that was led if you have it. If you don't, you can play anything. An off-suit card can only win if it's in the suit that was led.
- **Ruffing:** playing a trump when another suit was led and you have none of it.

Trump is chosen in up to two rounds, starting to the dealer's left and ending with the dealer:

- **First round:** each player can pass, or **order up** the up card, which makes its suit trump. The dealer takes the card into their hand and discards one.
- **Second round:** if everyone passed, the up card is turned down. Each player can pass, or call any other suit as trump. If it gets back to the dealer, they have to call.

The team that called scores 1 point for winning three or four tricks, and 2 for winning all five. If they win fewer than three, the other team scores 2. A player who calls can also **go alone**: their partner sits out, and winning all five tricks scores 4.

In these rules, ordering up the card when your partner is the dealer always means going alone. Your partner sits out, so nobody picks up the card.

### Choosing trump

Add up what your hand is worth with a suit as trump:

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
| each suit you have no cards in, if you have any trump | 0.2 |

In the first round, order up the card if your total is high enough:

| who is dealing | order up with | how to count |
| --- | ---: | --- |
| you | 2 | count the hand you'd have after picking up the card and discarding |
| your partner | 2.5 | count your hand as it is. You'll be going alone |
| the other team | 2.5, and go alone | subtract what the up card is worth as a trump, because the dealer gets it |

In the second round, count your hand for each suit you can call, and add 0.25 for the suit of the same colour as the card that was turned down. Call your best suit if it's worth 2 or more. If you're the dealer and everyone else passed, call your best suit whatever it's worth.

- **Going alone:** go alone on any call worth 2.75 or more.
- **When your team has 8 or 9 points:** don't go alone, because winning all five tricks with your partner is already enough to win the game. If the other team is dealing, you still need 2.5 to order up, but your partner plays too. The only time you still go alone is when you order up your partner, because you have to.
- **When your team has 9 points:** call with 0.5 less than usual, unless the other team has exactly 8. Don't do this when ordering up your partner.
- **Discarding as the dealer:** if you have an off-suit card that's your only one in its suit and isn't an ace, discard it. If you have several, discard the lowest. Otherwise discard your lowest off-suit card that isn't an ace. If you only have trumps and aces, discard your lowest off-suit ace, or your lowest trump if you have no aces.

For example, say it's the second round, a spade was turned down, and you have J♥ 10♥ A♣ Q♣ 9♠. With hearts as trump, the right bower is worth 1, the ten 0.46, the ace of clubs 0.6, and having no diamonds 0.2. That's 2.26, enough to call hearts but not to go alone.

### Playing your cards

When you lead a trick:

1. If you or your partner called trump, lead your highest trump, as long as you have a bower or at least two trumps.
2. Otherwise lead an off-suit ace. If you have more than one, pick the one from the suit you have the fewest cards in. If you have none, lead your highest off-suit card. Don't lead trump unless it's all you have.

When someone else led:

3. If your partner is winning the trick, play your lowest card. The exception is an off-suit ace that would win the trick: play it if someone still has to play after you.
4. If your partner isn't winning and you can win the trick, do it. Use your lowest card that wins if you're ruffing or you're the last to play. Otherwise use your highest.
5. If you can't win the trick, play your lowest card. But if you have a trump and don't have to follow suit, first get rid of an off-suit card that's your only one in its suit and isn't an ace. That lets you ruff that suit later.

"Lowest" means off-suit cards before trumps. The most important things to remember are to lead trump only when your team called it, and not to waste high cards on tricks a lower one would win.
