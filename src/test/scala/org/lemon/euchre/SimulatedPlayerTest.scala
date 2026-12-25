package org.lemon.euchre

import org.lemon.euchre.Generators.{*, given}
import org.lemon.euchre.strategies.*
import org.scalacheck.*
import org.scalacheck.Arbitrary.*
import org.scalacheck.Prop.*

import scala.collection.mutable
import scala.util.Random

class SimulatedPlayerTest extends UnitTest:

  private val rule = RuleBidder.tuned

  /** Bids like `rule`, but never says it goes alone and always discards the up card. */
  private object Contrary extends Bidder:
    def orderUp(view: BidView): Option[Call] = rule.orderUp(view).map(_.copy(alone = false))
    def callTrump(view: BidView): Option[Call] = rule.callTrump(view).map(_.copy(alone = false))
    def stickTrump(view: BidView): Call = rule.stickTrump(view).copy(alone = false)
    def discard(view: BidView, trump: Suit): Card = view.upCard

  /** Every view of one hand bid with `bidder` and played like `PartnerHighLow`, each with the cards everyone really
    * held at the time and the dealer's real discard, if they picked up.
    */
  private def playedHand(
      bidder: Bidder,
      seed: Long,
      dealer: Seat,
      score: Map[Team, Int] = Team.values.map(_ -> 0).toMap
  ): (HandResult, Seq[(PlayView, SampledDeal)]) =
    val views = mutable.Buffer.empty[PlayView]
    val recorder = new Player:
      def play(view: PlayView): Card =
        views += view
        PartnerHighLow.play(view)
    val strategies = Seat.values.map(seat => seat -> Composite("recorder", bidder, recorder)).toMap
    val result = Game(strategies, Random(seed)).playHand(dealer, Random(~seed).shuffle(Card.all), score)
    val started = views.groupBy(_.seat).view.mapValues(_.head.hand).toMap
    val discard = started.get(dealer).flatMap(kept => (result.dealt(dealer) + result.upCard -- kept).toSeq.headOption)
    val deals = views.toSeq.map(view =>
      val played = Cards.from((view.tricks :+ view.trick).flatMap(_.cards))
      val hands = Seat.values.toVector.map(seat => started.getOrElse(seat, Cards.empty) -- played)
      view -> SampledDeal(hands, discard.filter(_ != result.upCard).toSeq, 1)
    )
    (result, deals)

  test("a view has the auction and every completed trick") {
    check(forAll { (seed: Long, dealer: Seat) =>
      val (result, views) = spyHand(PartnerHighLow, seed, dealer)
      views.forall(view =>
        val active = Seat.values.size - view.sittingOut.size
        view.auction.dealer == dealer && view.auction.upCard == result.upCard && view.auction.round == result.round &&
        view.tricks.size == Game.handSize - view.hand.size &&
        view.tricks.forall(_.size == active) &&
        view.tricks.lastOption.forall(trick =>
          view.trick.plays.headOption.fold(trick.winner == view.seat)(_._1 == trick.winner)
        )
      )
    })
  }

  test("a sampled deal shares out exactly the unseen cards, as each seat could hold them") {
    check(
      forAll { (seed: Long, dealer: Seat) =>
        val (_, views) = spyHand(PartnerHighLow, seed, dealer)
        views.forall(view =>
          SampledDeal(view).forall(deal =>
            def size(seat: Seat) =
              if view.sittingOut.contains(seat) then 0
              else view.hand.size - view.trick.cardOf(seat).size
            val held = deal.hands.flatMap(_.toSeq)
            deal.hands(view.seat.ordinal) == view.hand &&
            Seat.values.forall(seat =>
              deal.hands(seat.ordinal).size == size(seat) &&
                deal.hands(seat.ordinal).subsetOf(view.knowledge.possible(seat))
            ) &&
            held.distinct.size == held.size &&
            (view.knowledge.unseen -- Cards.from(held)) == Cards.from(deal.rest) &&
            deal.weight > 0
          )
        )
      },
      minSuccessful(200)
    )
  }

  test("weights make every possible deal equally likely") {
    val (x, y, z) = (parse("9♥"), parse("T♥"), parse("9♣"))
    val mine = parse("A♠")
    val possible = Map(
      Seat.Down -> Cards(mine),
      Seat.Left -> Cards(x, y),
      Seat.Up -> Cards(x, z),
      Seat.Right -> Cards(x, y, z),
    )
    val knowledge =
      Knowledge(Seat.Down, Cards(x, y, z).complement, Seat.values.toVector.map(possible))
    val auction = Auction(Seat.Right, parse("K♦"), 2, Map.empty)
    val view =
      PlayView(
        Seat.Down,
        Cards(mine),
        Trick(Suit.Spades),
        Seat.Down,
        false,
        knowledge,
        Random(1),
        auction,
        Vector.empty
      )
    val deals = Seq.fill(40_000)(SampledDeal(view)).flatten
    val shares = deals.groupMapReduce(_.hands)(_.weight)(_ + _).view.mapValues(_ / deals.map(_.weight).sum).toMap
    shares.size shouldBe 3
    shares.values.foreach(_ shouldBe 1.0 / 3 +- 0.015)
  }

  test("the real deal always fits the bidding when everyone bids like the model") {
    check(
      forAll { (seed: Long, dealer: Seat) =>
        Seq(rule, LearnedBidder.fitted, StuckDealer, Contrary).forall(bidder =>
          val (_, deals) = playedHand(bidder, seed, dealer)
          deals.forall((view, deal) => deal.fitsBidding(view, bidder))
        )
      },
      minSuccessful(300)
    )
  }

  test("the real deal fits score-aware bidding at any score") {
    val points = Gen.choose(0, Game.winningScore - 1)
    check(
      forAll(arbitrary[Long], arbitrary[Seat], points, points) { (seed, dealer, upDown, leftRight) =>
        val bidder = ScoreAwareBidder.fitted
        val (_, deals) = playedHand(bidder, seed, dealer, Map(Team.UpDown -> upDown, Team.LeftRight -> leftRight))
        deals.forall((view, deal) => deal.fitsBidding(view, bidder))
      },
      minSuccessful(300)
    )
  }

  test("a deal fits exactly when bidding it again goes the same way") {
    var (fitting, unfitting) = (0, 0)
    check(
      forAll { (seed: Long, dealer: Seat) =>
        val (result, deals) = playedHand(rule, seed, dealer)
        deals.filterNot(_._1.alone).forall((view, _) =>
          SampledDeal(view).forall(deal =>
            val held = Seat.values
              .map(seat =>
                seat -> (deal.hands(seat.ordinal) ++ Cards.from((view.tricks :+ view.trick).flatMap(_.cardOf(seat))))
              )
              .toMap
            val discard =
              if result.round == 2 then None
              else if dealer == view.seat then
                (view.knowledge.seen & result.dealt(dealer) -- held(dealer)).toSeq.headOption
              else if held(dealer).contains(result.upCard) then deal.rest.headOption
              else Some(result.upCard)
            val dealt = discard.fold(held)(card =>
              if dealer == view.seat then held.updated(dealer, result.dealt(dealer))
              else held.updated(dealer, held(dealer) + card - result.upCard)
            )
            val again = Game(Seat.values.map(_ -> Composite("again", rule, PartnerHighLow)).toMap, Random(0))
              .playHand(dealer, Game.deck(dealer, dealt, result.upCard))
            val sameDiscard = discard.forall(card =>
              dealer == view.seat ||
                rule.discard(BidView(dealer, dealer, held(dealer) + card, result.upCard, Random(0)), view.trump) == card
            )
            val same =
              sameDiscard && again.caller == result.caller && again.call == result.call && again.round == result.round
            if same then fitting += 1 else unfitting += 1
            deal.fitsBidding(view, rule) == same
          )
        )
      },
      minSuccessful(300)
    )
    fitting should be > 100
    unfitting should be > 100
  }

  test("playing the real deal out gives the hand's real points") {
    check(
      forAll { (seed: Long, dealer: Seat) =>
        val (result, deals) = playedHand(rule, seed, dealer)
        deals.forall((view, deal) =>
          SimulatedPlayer().points(view, deal.hands, PartnerHighLow.play(view)) ==
            SimulatedCalls.points(result, view.seat.team)
        )
      },
      minSuccessful(300)
    )
  }

  test("plays a playable card, with or without the bidding") {
    check(
      forAll { (seed: Long, dealer: Seat) =>
        Seq(None, Some(rule)).forall(bidder =>
          spyHand(SimulatedPlayer(3, bidder = bidder), seed, dealer)._2.nonEmpty
        )
      },
      minSuccessful(50)
    )
  }

  test("samples only deals that fit the bidding, as many as it's asked for") {
    check(
      forAll { (seed: Long, dealer: Seat) =>
        val (_, deals) = playedHand(rule, seed, dealer)
        val (view, _) = deals.head
        val sampled = SimulatedPlayer(5, bidder = Some(rule)).sample(view)
        val any = SimulatedPlayer(5).sample(view)
        any.size == 5 && sampled.nonEmpty && sampled.size <= 5 &&
        (sampled.forall(_.fitsBidding(view, rule)) || !sampled.exists(_.fitsBidding(view, rule)))
      },
      minSuccessful(100)
    )
  }

  test("falls back to any deal when none fit the bidding") {
    val (_, deals) = playedHand(StuckDealer, 1, Seat.Down)
    val neverStuck = Forced(Map(1 -> Some(Call(deals.head._1.auction.upCard.suit))), StuckDealer)
    SimulatedPlayer(5, bidder = Some(neverStuck)).sample(deals.head._1) should have size 5
  }

  test("comparing a player with itself is even, and swapping the players flips the gain") {
    CardPlay.compare(PartnerHighLow, PartnerHighLow, rule, 50, 1) shouldBe (0.0, 0.0)
    val (gain, error) = CardPlay.compare(PartnerHighLow, Low, rule, 300, 1)
    val (loss, sameError) = CardPlay.compare(Low, PartnerHighLow, rule, 300, 1)
    gain should be > 0.0
    loss shouldBe -gain +- 1e-9
    sameError shouldBe error +- 1e-9
  }

  test("gains points on PartnerHighLow") {
    val (gain, error) = CardPlay.compare(SimulatedPlayer(20), PartnerHighLow, rule, 150, 1)
    gain should be > 2 * error
  }
