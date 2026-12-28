package org.lemon.euchre

import org.lemon.euchre.strategies.*

import scala.collection.mutable
import scala.collection.parallel.CollectionConverters.*
import scala.util.Random

/** Solves the rest of a hand with every card visible, each team playing to win as many tricks as it can.
  *
  * @param opponents how the other team plays, if `view.seat`'s team knows. It must only look at its hand and the current
  *   trick, and play the same card each time. If none, the other team sees every card and plays perfectly too.
  */
final class PerfectPlay(view: PlayView, hands: Vector[Cards], opponents: Option[Player] = None):
  private val solved = mutable.LongMap.empty[Int]

  /** @return the points `view.seat`'s team gets for the hand after each card it can play now */
  def values: Seq[(Card, Int)] =
    view.playable.toSeq.map(card => card -> view.points(view.callerTricks + play(view.trick, view.seat, hands, card)))

  /** @return the most points `view.seat`'s team can get for the hand */
  def best: Int = values.map(_._2).max

  /** @return the tricks the calling team wins from this one on, once `seat` plays `card` */
  private def play(trick: Trick, seat: Seat, hands: Vector[Cards], card: Card): Int =
    callerTricks(trick :+ (seat -> card), view.after(seat), hands.updated(seat.ordinal, hands(seat.ordinal) - card))

  private def callerTricks(trick: Trick, seat: Seat, hands: Vector[Cards]): Int =
    if view.isComplete(trick) then
      val winner = trick.winner
      val won = if winner.team == view.caller.team then 1 else 0
      if hands(winner.ordinal).isEmpty then won else won + fromLead(winner, hands)
    else
      val hand = hands(seat.ordinal)
      opponents.filter(_ => seat.team != view.seat.team) match
        case Some(player) =>
          play(trick, seat, hands, player.play(view.copy(seat = seat, hand = hand, trick = trick)))
        case None =>
          val cards = if opponents.isEmpty then distinct(trick, seat, hands) else trick.playable(hand)
          val outcomes = cards.iterator.map(play(trick, seat, hands, _))
          if seat.team == view.caller.team then outcomes.max else outcomes.min

  /** @return the cards `seat` can play, with only one of any that no card left in the trick or another hand separates */
  private def distinct(trick: Trick, seat: Seat, hands: Vector[Cards]): Cards =
    val playable = trick.playable(hands(seat.ordinal))
    if playable.size == 1 then playable
    else
      val others = trick.cards.foldLeft(hands.updated(seat.ordinal, Cards.empty).foldLeft(Cards.empty)(_ ++ _))(_ + _)
      playable.filter(card => !redundant(card, playable, others))

  private def redundant(card: Card, playable: Cards, others: Cards): Boolean =
    var below = ladder(card.ordinal)
    while below >= 0 && !others.contains(Card.fromOrdinal(below)) && !playable.contains(Card.fromOrdinal(below)) do
      below = ladder(below)
    below >= 0 && playable.contains(Card.fromOrdinal(below))

  /** The ordinal of the next lower card of each card's suit, or -1. */
  private val ladder: Array[Int] =
    val next = Array.fill(Card.all.size)(-1)
    Card.all.groupBy(_.effectiveSuit(view.trump)).values.foreach { suit =>
      val sorted = suit.sortBy(Ranking.score(view.trump, _))
      sorted.zip(sorted.tail).foreach((low, high) => next(high.ordinal) = low.ordinal)
    }
    next

  /** Every hand is the deal less the cards already played, so the cards left and the leader identify the position. */
  private def fromLead(leader: Seat, hands: Vector[Cards]): Int =
    val left = hands.foldLeft(Cards.empty)(_ ++ _)
    solved.getOrElseUpdate(
      left.bits.toLong * Seat.values.size + leader.ordinal,
      callerTricks(Trick(view.trump), leader, hands)
    )

/** Plays a card that wins the most points with every card visible, the one `PartnerHighLow` would play if it's one of
  * them.
  *
  * @param opponents as in `PerfectPlay`
  */
final case class PerfectPlayer(opponents: Option[Player] = None) extends SightedPlayer:
  def play(view: PlayView, hands: Vector[Cards]): Card =
    if view.playable.size == 1 then view.playable.iterator.next()
    else
      val values = PerfectPlay(view, hands, opponents).values.toMap
      val usual = PartnerHighLow.play(view)
      (usual +: view.playable.toSeq).maxBy(values)

/** How `player` does against perfect play with every card visible.
  *
  * @param plays the times it had more than one card to choose from
  * @param mistakes the plays that gave up points, if everyone played perfectly afterwards
  * @param pointsLost the points they gave up
  */
final case class Mistakes(plays: Int, mistakes: Int, pointsLost: Int):
  def +(other: Mistakes): Mistakes =
    Mistakes(plays + other.plays, mistakes + other.mistakes, pointsLost + other.pointsLost)

object Mistakes:
  val none: Mistakes = Mistakes(0, 0, 0)

  def of(view: PlayView, hands: Vector[Cards], played: Card): Mistakes =
    if view.playable.size == 1 then none
    else
      val values = PerfectPlay(view, hands).values
      val lost = values.map(_._2).max - values.toMap.apply(played)
      Mistakes(1, if lost > 0 then 1 else 0, lost)

  /** @return the mistakes `player` makes at every seat over `deals` random deals, all bid like `bidder` */
  def count(player: Player, bidder: Bidder, deals: Int, seed: Long): Mistakes =
    val rng = Random(seed)
    val setups =
      Seq.fill(deals)((rng.shuffle(Card.all), Seat.fromOrdinal(rng.nextInt(Seat.values.size)), rng.nextLong()))
    setups.par.map { (deck, dealer, playSeed) =>
      var found = none
      val checked = new SightedPlayer:
        def play(view: PlayView, hands: Vector[Cards]): Card =
          val card = player.play(view)
          found += of(view, hands, card)
          card
      val seats = Seat.values.map(seat => seat -> Composite(s"$seat", bidder, player)).toMap
      Game(seats, Random(playSeed), Seat.values.map(_ -> checked).toMap).playHand(dealer, deck)
      found
    }.fold(none)(_ + _)

/** Compares bidding with a team that sees every card and knows how the other team bids. */
object PerfectBids:
  /** @return every way `team` can end the auction, with the decision it ends on, if the other team bids like `others` */
  def endings(auction: Seq[Decision], team: Team, others: Bidder): Seq[(Decision, Option[Call])] =
    val (open, rest) =
      auction.span(decision => decision.seat.team == team || SimulatedCalls.bid(decision, others).isEmpty)
    val ours = open.filter(_.seat.team == team).flatMap(decision => decision.options.flatten.map(decision -> Some(_)))
    ours ++ rest.headOption.map(decision => decision -> SimulatedCalls.bid(decision, others))

  /** @return how `team` bidding like `bidder` ends the auction, if the other team bids like `others` */
  def ending(auction: Seq[Decision], team: Team, bidder: Bidder, others: Bidder): (Decision, Option[Call]) =
    auction.iterator
      .map(decision =>
        decision -> SimulatedCalls.bid(decision, if decision.seat.team == team then bidder else others)
      )
      .find(_._2.nonEmpty)
      .get

  /** @param points each bidder's points per hand
    * @param best the points per hand of the best bids with every card visible
    * @param errors the standard errors of what each bidder gives up against those
    */
  final case class Result(points: Seq[Double], best: Double, errors: Seq[Double])

  /** Bids random deals from each side against `others`. The dealer discards like `others`.
    *
    * @param cardPlay for each result, how every seat plays tricks: like the `SightedPlayer`, or like `player` if there
    *   isn't one
    */
  def compare(
      bidders: Seq[Bidder],
      others: Bidder,
      cardPlay: Seq[Option[SightedPlayer]],
      deals: Int,
      seed: Long,
      player: Player = PartnerHighLow,
  ): Seq[Result] =
    val rng = Random(seed)
    val setups = Seq.fill(deals)((rng.shuffle(Card.all), Seat.fromOrdinal(rng.nextInt(Seat.values.size))))
    val points = setups.par.map { (deck, dealer) =>
      val order = (1 to Seat.values.size).map(dealer.offset)
      val dealt = order.zip(deck.grouped(Game.handSize).map(Cards.from)).toMap
      val auction = SimulatedCalls.auction(dealer, dealt, deck(Seat.values.size * Game.handSize))
      val sides = Team.values.toSeq.map { team =>
        val open = endings(auction, team, others)
        val made = bidders.map(ending(auction, team, _, others))
        cardPlay.map { sighted =>
          val values = open.map((decision, call) =>
            val hand = SimulatedCalls.play(decision, call, dealt, others, player, 0, sighted)
            (decision, call) -> SimulatedCalls.points(hand, team).toDouble
          ).toMap
          made.map(values) :+ values.values.max
        }
      }
      sides.transpose.map(_.transpose.map(_.sum / sides.size))
    }.seq
    points.transpose.map(result)

  /** @param points for each deal, each bidder's points and then the best */
  private[euchre] def result(points: Seq[Seq[Double]]): Result =
    val deals = points.size
    val means = points.transpose.map(_.sum / deals)
    val errors = means.init.indices.map { i =>
      val gaps = points.map(row => row.last - row(i))
      val mean = gaps.sum / deals
      math.sqrt(gaps.map(gap => (gap - mean) * (gap - mean)).sum / math.max(1, deals - 1) / deals)
    }
    Result(means.init, means.last, errors)

/** Compares the trick players with players who see every card: `runPerfectPlay [deals=5000] [games=2000] [seed=1]
  * [samples=50]`. Every seat bids like `RuleBidder.tuned`.
  */
@main
def runPerfectPlay(args: String*): Unit =
  val deals = args.lift(0).fold(5000)(_.toInt)
  val games = args.lift(1).fold(2000)(_.toInt)
  val seed = args.lift(2).fold(1L)(_.toLong)
  val players = Seq[(String, Player)](
    "Random" -> RandomStrategy,
    "HighLow" -> HighLow,
    "PartnerHighLow" -> PartnerHighLow,
    "CardCounting" -> CardCounting,
    "SimulatedPlayer" -> SimulatedPlayer(args.lift(3).fold(50)(_.toInt)),
  )
  val bidder = RuleBidder.tuned
  println("| player | choices that give up points | points given up per team per hand |")
  println("| --- | ---: | ---: |")
  players.foreach((name, player) =>
    val found = Mistakes.count(player, bidder, deals, seed)
    val share = 100.0 * found.mistakes / found.plays
    println(f"| $name | $share%.1f%% | ${found.pointsLost / (2.0 * deals)}%.3f |")
  )
  println("\n| sees every card | against | points gained per hand | standard error | game wins |")
  println("| --- | --- | ---: | ---: | ---: |")
  def row(sees: String, player: PerfectPlayer, name: String, other: Player): Unit =
    val (gain, error) = CardPlay.compare(player, other, bidder, deals, seed)
    val wins = 100 * CardPlay.gameWins(player, other, bidder, games, seed)
    println(f"| $sees | $name | $gain%+.3f | $error%.3f | $wins%.1f%% |")
  players.foreach((name, other) => row("yes", PerfectPlayer(), name, other))
  row("yes, and knows how the others play", PerfectPlayer(Some(PartnerHighLow)), "PartnerHighLow", PartnerHighLow)

/** Compares the bidders with a team that sees every card and knows how the others bid: `runPerfectBids [deals=5000]
  * [seed=1] [oracleSamples=0] [play=0]`. The other team bids like `LearnedBidder.fitted`. Adds `OracleBidder` if
  * `oracleSamples` isn't 0. Every seat plays tricks like `play`, as in `CardPlay.named`, then like `PerfectPlayer`.
  */
@main
def runPerfectBids(args: String*): Unit =
  val deals = args.lift(0).fold(5000)(_.toInt)
  val seed = args.lift(1).fold(1L)(_.toLong)
  val samples = args.lift(2).fold(0)(_.toInt)
  val play = args.lift(3).getOrElse("0")
  val player = CardPlay.named(play)
  val learned = LearnedBidder.fitted
  val bidders = Seq[(String, Bidder)](
    "StuckDealer" -> StuckDealer,
    "RuleBidder.tuned" -> RuleBidder.tuned,
    "RuleBidder.improved" -> RuleBidder.improved,
    "LearnedBidder" -> learned,
    "ScoreAwareBidder" -> ScoreAwareBidder.fitted,
  ) ++ Option.when(samples > 0)("OracleBidder" -> OracleBidder(samples, learned, player))
  val cardPlay = Seq(CardPlay.label(play) -> None, "perfect" -> Some(PerfectPlayer()))
  val results = PerfectBids.compare(bidders.map(_._2), learned, cardPlay.map(_._2), deals, seed, player)
  cardPlay.map(_._1).zip(results).foreach { case (play, PerfectBids.Result(points, best, errors)) =>
    println(
      s"\nEvery seat's card play: $play. The other team bids like LearnedBidder.\n\n| bidder | points per hand | given up | standard error |"
    )
    println("| --- | ---: | ---: | ---: |")
    bidders.map(_._1).lazyZip(points).lazyZip(errors).foreach((name, mean, error) =>
      println(f"| $name | $mean%+.3f | ${best - mean}%.3f | $error%.3f |")
    )
    println(f"| sees every card | $best%+.3f | | |")
  }
