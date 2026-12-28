package org.lemon.euchre

import org.lemon.euchre.Generators.{*, given}
import org.lemon.euchre.strategies.*
import org.scalacheck.*
import org.scalacheck.Arbitrary.*
import org.scalacheck.Prop.*

import scala.collection.mutable
import scala.util.Random

class PerfectPlayTest extends UnitTest:

  private val rule = RuleBidder.tuned

  /** Plays one hand with random bidding, where `sighted` seats see every card and the rest play like `player`.
    * @return the result, and every sighted seat's view, the hands it was shown and the card it played
    */
  private def play(
      sighted: Map[Seat, SightedPlayer],
      player: Player,
      seed: Long,
      dealer: Seat,
  ): (HandResult, Seq[(PlayView, Vector[Cards], Card)]) =
    val seen = mutable.Buffer.empty[(PlayView, Vector[Cards], Card)]
    val recorders = sighted.map((seat, sighted) =>
      val recorder: SightedPlayer = (view, hands) =>
        val card = sighted.play(view, hands)
        seen += ((view, hands, card))
        card
      seat -> recorder
    )
    val strategies = Seat.values.map(_ -> Spy(player, mutable.Buffer.empty)).toMap
    val result = Game(strategies, Random(seed), recorders).playHand(dealer, Random(~seed).shuffle(Card.all))
    (result, seen.toSeq)

  /** Sees every card but plays like `player`. */
  private def blind(player: Player): SightedPlayer = (view, _) => player.play(view)

  private def seats(team: Team, player: SightedPlayer) = Seat.values.filter(_.team == team).map(_ -> player).toMap
  private def everyone(player: SightedPlayer) = Seat.values.map(_ -> player).toMap

  test("sighted seats see each hand as it stands") {
    check(
      forAll { (seed: Long, dealer: Seat) =>
        val (_, seen) = play(everyone(blind(RandomStrategy)), RandomStrategy, seed, dealer)
        val kept = seen.map((view, _, _) => view.seat -> view).reverse.toMap.view.mapValues(_.hand).toMap
        seen.nonEmpty && seen.forall((view, hands, _) =>
          val played = Cards.from((view.tricks :+ view.trick).flatMap(_.cards))
          hands == Seat.values.toVector.map(seat => kept.getOrElse(seat, Cards.empty) -- played)
        )
      },
      minSuccessful(300)
    )
  }

  test("only the sighted seats see the cards") {
    check(
      forAll { (seed: Long, dealer: Seat, team: Team) =>
        val (_, seen) = play(seats(team, blind(RandomStrategy)), RandomStrategy, seed, dealer)
        seen.nonEmpty && seen.forall(_._1.seat.team == team)
      },
      minSuccessful(100)
    )
  }

  test("a perfect team never gets less than the hand is worth, and never more against a perfect team") {
    check(
      forAll(arbitrary[Long], arbitrary[Seat], arbitrary[Team], Gen.oneOf(allFast)) { (seed, dealer, team, player) =>
        def points(sighted: Map[Seat, SightedPlayer]) =
          val (result, seen) = play(sighted, player, seed, dealer)
          (SimulatedCalls.points(result, team), seen)
        val (worth, seen) = points(everyone(PerfectPlayer()))
        val (first, hands, _) = seen.head
        val solved = PerfectPlay(first, hands).best
        val fromTeam = if first.seat.team == team then solved else -solved
        fromTeam == worth &&
        points(seats(team, PerfectPlayer()))._1 >= worth &&
        points(seats(team.other, PerfectPlayer()))._1 <= worth
      },
      minSuccessful(300)
    )
  }

  /** Picks a card by exactly which cards are in the trick, so no two cards are interchangeable to it. */
  private object Fickle extends Player:
    def play(view: PlayView): Card =
      val cards = view.playable.toSeq
      cards(view.trick.cards.map(_.rank.ordinal).sum % cards.size)

  test("knowing how the others play gets exactly the points it expects, and no fewer than any other way of playing") {
    val known = Gen.oneOf(PartnerHighLow, Fickle)
    check(
      forAll(arbitrary[Long], arbitrary[Seat], arbitrary[Team], known, Gen.oneOf(allFast)) {
        (seed, dealer, team, opponents, other) =>
          def points(player: SightedPlayer) =
            val (result, seen) = play(seats(team, player), opponents, seed, dealer)
            (SimulatedCalls.points(result, team), seen)
          val (most, seen) = points(PerfectPlayer(Some(opponents)))
          seen.forall((view, hands, _) => PerfectPlay(view, hands, Some(opponents)).best == most) &&
          points(PerfectPlayer())._1 <= most &&
          points(blind(other))._1 <= most
      },
      minSuccessful(300)
    )
  }

  test("a perfect player plays like PartnerHighLow when that's as good as anything") {
    check(
      forAll { (seed: Long, dealer: Seat) =>
        val (_, seen) = play(everyone(PerfectPlayer()), RandomStrategy, seed, dealer)
        seen.forall((view, hands, card) =>
          val values = PerfectPlay(view, hands).values.toMap
          val usual = PartnerHighLow.play(view)
          values.keySet == view.playable.toSeq.toSet && values(card) == values.values.max &&
          (card == usual || values(usual) < values(card))
        )
      },
      minSuccessful(200)
    )
  }

  /** Down leads with two tricks to go and spades trump, and the calling team has won two so far. */
  private def ending(down: String, left: String, up: String, right: String): (PlayView, Vector[Cards]) =
    val hands = Vector(down, left, up, right).map(cards)
    def won(leader: Seat, plays: String) =
      plays.split(" ").map(parse).zipWithIndex.foldLeft(Trick(Suit.Spades))((trick, play) =>
        trick :+ (leader.offset(play._2) -> play._1)
      )
    val tricks = Vector(
      won(Seat.Down, "J♠ 9♠ T♥ T♠"),
      won(Seat.Down, "9♣ A♣ T♣ Q♣"),
      won(Seat.Left, "J♥ 9♥ K♥ A♥"),
    )
    val auction = Auction(Seat.Right, parse("9♦"), 2, Map.empty)
    val knowledge = Knowledge.start(Seat.Down, hands.head, parse("9♦"), None, None)
    (
      PlayView(Seat.Down, hands.head, Trick(Suit.Spades), Seat.Down, false, knowledge, Random(1), auction, tricks),
      hands
    )

  test("finds the only play that makes the call") {
    val (view, hands) = ending("Q♠ K♦", "K♠ Q♥", "Q♦ K♣", "T♦ J♦")
    PerfectPlay(view, hands).values.toMap shouldBe Map(parse("Q♠") -> -2, parse("K♦") -> 1)
  }

  test("tells the king from the queen if the others play differently after them") {
    val ruffsUnlessKing: Player = view =>
      if view.trick.cards.contains(parse("K♦")) then Ranking.worst(view.playable, view.trump)
      else Ranking.best(view.playable, view.trump)
    val (view, hands) = ending("T♦ A♦", "J♦ K♣", "Q♦ K♦", "K♠ Q♥")
    PerfectPlay(view, hands, Some(ruffsUnlessKing)).values.toMap shouldBe Map(parse("T♦") -> 1, parse("A♦") -> 1)
    PerfectPlay(view, hands).values.toMap shouldBe Map(parse("T♦") -> -2, parse("A♦") -> -2)
  }

  test("a mistake costs the points it gives up, and only choices count") {
    val (view, hands) = ending("Q♠ K♦", "K♠ Q♥", "Q♦ K♣", "T♦ J♦")
    Mistakes.of(view, hands, parse("Q♠")) shouldBe Mistakes(1, 1, 3)
    Mistakes.of(view, hands, parse("K♦")) shouldBe Mistakes(1, 0, 0)
    val last = view.copy(hand = cards("K♦"))
    Mistakes.of(last, hands.map(hand => Cards.from(hand.toSeq.take(1))), parse("K♦")) shouldBe Mistakes.none
    Mistakes(1, 2, 3) + Mistakes(10, 20, 30) shouldBe Mistakes(11, 22, 33)
  }

  test("the points two players give up explain how their hand differs from perfect play") {
    check(
      forAll { (seed: Long, dealer: Seat) =>
        val (result, seen) = play(everyone(blind(PartnerHighLow)), RandomStrategy, seed, dealer)
        val worth = PerfectPlay(seen.head._1, seen.head._2).best
        val lost =
          seen.groupMapReduce(_._1.seat.team)((view, hands, card) => Mistakes.of(view, hands, card).pointsLost)(
            _ + _
          ).withDefaultValue(0)
        val team = seen.head._1.seat.team
        SimulatedCalls.points(result, team) == worth - lost(team) + lost(team.other)
      },
      minSuccessful(200)
    )
  }

  test("random play makes more mistakes than PartnerHighLow, on the same deals each time") {
    val random = Mistakes.count(RandomStrategy, rule, 100, 1)
    val sensible = Mistakes.count(PartnerHighLow, rule, 100, 1)
    random.pointsLost should be > sensible.pointsLost
    sensible.mistakes should (be > 0 and be <= sensible.pointsLost)
    sensible.plays should (be > 500 and be < 2000)
    Mistakes.count(PartnerHighLow, rule, 100, 1) shouldBe sensible
    Mistakes.count(PartnerHighLow, rule, 100, 2) should not be sensible
  }

  test("seeing every card gains points and wins games") {
    val (gain, error) = CardPlay.compare(PerfectPlayer(), PartnerHighLow, rule, 200, 1)
    val (most, _) = CardPlay.compare(PerfectPlayer(Some(PartnerHighLow)), PartnerHighLow, rule, 200, 1)
    gain should be > 3 * error
    most should be > gain
    CardPlay.gameWins(PerfectPlayer(Some(PartnerHighLow)), PartnerHighLow, rule, 20, 1) should be > 0.7
  }

  test("game wins are even for a player against itself, and flip when the players swap") {
    CardPlay.gameWins(PartnerHighLow, PartnerHighLow, rule, 60, 1) shouldBe 0.5
    val wins = CardPlay.gameWins(PartnerHighLow, Low, rule, 60, 1)
    wins should be > 0.5
    CardPlay.gameWins(Low, PartnerHighLow, rule, 60, 1) shouldBe 1 - wins +- 1e-9
    CardPlay.gameWins(PartnerHighLow, Low, rule, 1000, 1) should not be CardPlay.gameWins(
      PartnerHighLow,
      Low,
      rule,
      1000,
      2
    )
  }

  private def auctionOf(seed: Long, dealer: Seat): Seq[Decision] =
    val dealt =
      (1 to Seat.values.size).map(dealer.offset).zip(Random(seed).shuffle(Card.all).grouped(5).map(Cards.from))
    SimulatedCalls.auction(dealer, dealt.toMap, Random(seed).shuffle(Card.all).last)

  private val bidders = Gen.oneOf(StuckDealer, rule, LearnedBidder.fitted)

  test("a team can end the auction with any bid before the other team calls") {
    check(
      forAll(arbitrary[Long], arbitrary[Seat], arbitrary[Team], bidders, bidders) { (seed, dealer, team, mine, other) =>
        val auction = auctionOf(seed, dealer)
        val endings = PerfectBids.endings(auction, team, other)
        val (ours, theirs) = endings.partition(_._1.seat.team == team)
        val end = theirs.headOption.fold(auction.size)((decision, _) => auction.indexOf(decision))
        val open = auction.take(end)
        endings.contains(PerfectBids.ending(auction, team, mine, other)) &&
        endings.forall(_._2.nonEmpty) && theirs.size <= 1 &&
        theirs.forall((decision, call) => SimulatedCalls.bid(decision, other) == call) &&
        open.filter(_.seat.team != team).forall(SimulatedCalls.bid(_, other).isEmpty) &&
        ours.toSet == open.filter(_.seat.team == team).flatMap(d =>
          d.options.flatten.map(call => d -> Some(call))
        ).toSet
      }
    )
  }

  test("the auction ends the way it does when everyone bids alike") {
    check(forAll(arbitrary[Long], arbitrary[Seat], arbitrary[Team], bidders) { (seed, dealer, team, bidder) =>
      val auction = auctionOf(seed, dealer)
      val dealt = auction.map(decision => decision.seat -> decision.hand).toMap
      PerfectBids.ending(auction, team, bidder, bidder) ==
        SimulatedCalls.decisions(dealer, dealt, auction.head.upCard, bidder).last
    })
  }

  test("bidding like the other team is even, and nobody beats seeing every card, whatever the card play") {
    val results = PerfectBids.compare(Seq(StuckDealer, rule), rule, Seq(None, Some(PerfectPlayer())), 60, 1)
    results.foreach { case PerfectBids.Result(points, best, errors) =>
      points(1) shouldBe 0.0 +- 1e-9
      points.head should be < points(1)
      best should be > points(1)
      errors.foreach(error => error should (be > 0.0 and be < 0.5))
    }
    results.head should not be results.last
  }

  test("runPerfectBids compares the bidders with the chosen card play, then with perfect play") {
    def report(play: String*) =
      val out = java.io.ByteArrayOutputStream()
      Console.withOut(out)(runPerfectBids((Seq("6", "4", "2") ++ play)*))
      out.toString
    val learned = LearnedBidder.fitted
    val reports = Seq("0" -> PartnerHighLow, "rules" -> RulePlayer()).map { (play, player) =>
      val bidders = Seq(StuckDealer, OracleBidder(2, learned, player))
      val Seq(result) = PerfectBids.compare(bidders, learned, Seq(None), 6, 4, player): @unchecked
      val printed = report(play)
      val lines = printed.linesIterator.toSeq
      lines(1) should include(CardPlay.label(play))
      lines(5) should startWith(f"| StuckDealer | ${result.points.head}%+.3f |")
      lines(10) should startWith(f"| OracleBidder | ${result.points.last}%+.3f |")
      printed
    }
    reports.map(_.linesIterator.toSeq(5)).distinct should have size 2
    report() shouldBe reports.head
  }

  test("the error is of what a bidder gives up on the same deals, not of its points") {
    PerfectBids.result(Seq(Seq(0, -1, 1), Seq(2, 1, 3))) shouldBe PerfectBids.Result(Seq(1, 0), 2, Seq(0, 0))
    PerfectBids.result(Seq(Seq(0, 1), Seq(0, 3))) shouldBe PerfectBids.Result(Seq(0), 2, Seq(1))
  }

  test("a bidder draws the same random numbers for the same decision, and different ones for others") {
    def draw(decision: Decision): Long =
      var drawn = 0L
      val drawing = new RandomBidder:
        override def orderUp(view: BidView): Option[Call] =
          drawn = view.rng.nextLong()
          None
        override def callTrump(view: BidView): Option[Call] = orderUp(view)
        override def stickTrump(view: BidView): Call =
          orderUp(view)
          super.stickTrump(view)
      SimulatedCalls.bid(decision, drawing)
      drawn
    check(forAll(decisions, decisions)((a, b) => draw(a) == draw(a) && (a == b || draw(a) != draw(b))))
    val auction = auctionOf(1, Seat.Down)
    auction.map(draw).distinct should have size auction.size
  }

  test("a team whose bidder calls at random still ends the auction with a bid open to it") {
    check(
      forAll(arbitrary[Long], arbitrary[Seat], arbitrary[Team]) { (seed, dealer, team) =>
        val auction = auctionOf(seed, dealer)
        val random = new RandomBidder {}
        PerfectBids.endings(auction, team, rule).contains(PerfectBids.ending(auction, team, random, rule))
      }
    )
  }

  private def allFast: Seq[Player] = Seq(RandomStrategy, Low, High, HighLow, PartnerHighLow, CardCounting)
