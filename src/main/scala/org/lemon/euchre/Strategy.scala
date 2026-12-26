package org.lemon.euchre

import scala.util.Random

final case class Call(trump: Suit, alone: Boolean = false)

/** @param score the points before this hand, from `seat`'s side */
final case class BidView(
    seat: Seat,
    dealer: Seat,
    hand: Cards,
    upCard: Card,
    rng: Random,
    score: Score = Score.start,
):
  def isDealer: Boolean = seat == dealer
  def position: Int = seat.position(dealer)

/** The public facts of a finished auction, besides the call itself.
  *
  * @param round 1 if the up card's suit was ordered up, 2 if trump was called after it was turned down
  * @param points each team's points before the hand
  */
final case class Auction(dealer: Seat, upCard: Card, round: Int, points: Map[Team, Int]):
  /** @return the score before the hand, from `seat`'s side */
  def score(seat: Seat): Score = Score(points(seat.team), points(seat.team.other))

/** @param tricks the hand's completed tricks, in order */
final case class PlayView(
    seat: Seat,
    hand: Cards,
    trick: Trick,
    caller: Seat,
    alone: Boolean,
    knowledge: Knowledge,
    rng: Random,
    auction: Auction,
    tricks: Vector[Trick],
):
  def trump: Suit = trick.trump
  def partner: Seat = seat.partner
  def playable: Cards = trick.playable(hand)
  def sittingOut: Option[Seat] = Option.when(alone)(caller.partner)

  /** @return the next seat to play after `seat`, skipping one that's sitting out */
  def after(seat: Seat): Seat = if sittingOut.contains(seat.next) then seat.next.next else seat.next

  /** @return whether every seat has played into `trick` */
  def isComplete(trick: Trick): Boolean = trick.size == Seat.values.size - sittingOut.size

  /** @return the tricks the calling team has already won */
  def callerTricks: Int = tricks.count(_.winner.team == caller.team)

  /** @return the points this seat's team gets for the hand if the calling team wins `callerTricks` in all, negative if
    *   the other team scores
    */
  def points(callerTricks: Int): Int =
    val made = Game.points(callerTricks, alone)
    val callerPoints = if made > 0 then made else -Game.euchrePoints
    if seat.team == caller.team then callerPoints else -callerPoints

trait Bidder:
  /** Round one: order up the up card, or pick it up as the dealer. The call must be in the up card's suit. The
    * dealer's partner always goes alone, and the dealer sits out without picking up.
    */
  def orderUp(view: BidView): Option[Call]

  /** Round two: name any suit except the turned down `view.upCard`'s. */
  def callTrump(view: BidView): Option[Call]

  /** Round two, when everyone else passed: the dealer must name a suit other than the turned down one. */
  def stickTrump(view: BidView): Call

  /** @param view the dealer's view, with the up card already in `view.hand` */
  def discard(view: BidView, trump: Suit): Card

trait Player:
  /** @return a card from `view.playable` */
  def play(view: PlayView): Card

/** Plays tricks seeing every card. Only the seats `Game` is told are sighted play this way, so an ordinary `Player`
  * can't look.
  */
trait SightedPlayer:
  /** @param hands each seat's remaining hand, by `Seat.ordinal`. Empty for a seat sitting out.
    * @return a card from `view.playable`
    */
  def play(view: PlayView, hands: Vector[Cards]): Card

trait Strategy extends Bidder, Player:
  def name: String

/** Bids with `bidder` and plays tricks with `player`. */
final case class Composite(name: String, bidder: Bidder, player: Player) extends Strategy:
  def orderUp(view: BidView): Option[Call] = bidder.orderUp(view)
  def callTrump(view: BidView): Option[Call] = bidder.callTrump(view)
  def stickTrump(view: BidView): Call = bidder.stickTrump(view)
  def discard(view: BidView, trump: Suit): Card = bidder.discard(view, trump)
  def play(view: PlayView): Card = player.play(view)

/** Bidding as in the paper: everyone passes, and the stuck dealer names the first legal suit. */
object StuckDealer extends StuckDealer

trait StuckDealer extends Bidder:
  def orderUp(view: BidView): Option[Call] = None
  def callTrump(view: BidView): Option[Call] = None
  def stickTrump(view: BidView): Call = Call(Suit.values.find(_ != view.upCard.suit).get)
  def discard(view: BidView, trump: Suit): Card = Ranking.worst(view.hand, trump)
