package org.lemon.euchre

import org.lemon.euchre.Generators.{*, given}
import org.lemon.euchre.strategies.*
import org.scalacheck.*
import org.scalacheck.Arbitrary.*
import org.scalacheck.Prop.*

import scala.util.Random

class RulePlayerTest extends UnitTest:

  private val rules = RulePlayer()
  private val spades = Suit.Spades

  /** Down's view, with spades trump, of a trick that `leader` led. */
  private def view(hand: String, trick: String = "", caller: Seat = Seat.Down, alone: Boolean = false): PlayView =
    val played = if trick.isEmpty then Seq.empty else trick.split(" ").toSeq.map(parse)
    val seats = Iterator.iterate(Seat.Down.offset(-1))(_.offset(-1)).filterNot(seat => alone && seat == caller.partner)
    val order = seats.take(played.size).toSeq.reverse
    val upCard = parse("9♦")
    PlayView(
      Seat.Down,
      cards(hand),
      Trick(spades, order.zip(played).toVector),
      caller,
      alone,
      Knowledge.start(Seat.Down, cards(hand), upCard, None, None),
      Random(1),
      Auction(Seat.Right, upCard, 2, Map.empty),
      Vector.empty,
    )

  private def played(view: PlayView, player: RulePlayer = rules): String = player.play(view).toString

  test("the calling team leads its highest trump with a bower or two trumps") {
    Seq(Seat.Down, Seat.Up).foreach { caller =>
      played(view("J♣ A♥ 9♦", caller = caller)) shouldBe "J♣"
      played(view("J♠ A♥ 9♦", caller = caller)) shouldBe "J♠"
      played(view("9♠ Q♠ A♥", caller = caller)) shouldBe "Q♠"
      played(view("A♠ A♥ 9♦", caller = caller)) shouldBe "A♥"
    }
    played(view("J♠ J♣ A♥"), RulePlayer(drawTrump = false)) shouldBe "A♥"
  }

  test("the other team saves its trump, leading an ace from its shortest suit or else its highest card") {
    Seq(Seat.Left, Seat.Right).foreach { caller =>
      played(view("J♠ J♣ A♥ T♥ A♦", caller = caller)) shouldBe "A♦"
      played(view("J♠ J♣ T♥ K♦ 9♦", caller = caller)) shouldBe "K♦"
      played(view("J♠ 9♠ A♠", caller = caller)) shouldBe "J♠"
    }
    played(view("J♠ J♣ A♥", caller = Seat.Left), RulePlayer(saveTrump = false)) shouldBe "J♠"
    played(view("A♥ T♥ A♦", caller = Seat.Left), RulePlayer(saveTrump = false)) shouldBe "A♦"
  }

  test("ruffs and wins from the last seat as cheaply as it can, and wins high otherwise") {
    played(view("J♠ 9♠ A♥", "K♦")) shouldBe "9♠"
    played(view("J♠ T♠ A♥", "K♦ 9♠")) shouldBe "T♠"
    played(view("Q♦ A♦ 9♥", "9♦ T♣ J♦")) shouldBe "Q♦"
    played(view("Q♦ A♦ 9♥", "J♦")) shouldBe "A♦"
    played(view("9♠ J♠ Q♠", "T♠")) shouldBe "J♠"
    played(view("Q♦ A♦ 9♥", "9♦ J♦", caller = Seat.Down, alone = true)) shouldBe "Q♦"
    played(view("J♠ 9♠ A♥", "K♦"), RulePlayer(winCheaply = false)) shouldBe "J♠"
  }

  test("leaves partner's tricks alone, but plays an ace if someone can still beat partner") {
    played(view("9♠ Q♥ A♥", "K♦ 9♦")) shouldBe "Q♥"
    played(view("T♦ A♦ 9♠", "K♦ 9♦")) shouldBe "A♦"
    played(view("T♦ A♦ 9♠", "9♦ K♦ J♦")) shouldBe "T♦"
    played(view("T♦ Q♦ 9♠", "J♦ 9♦")) shouldBe "T♦"
    played(view("9♠ A♠ Q♥", "K♠ T♠")) shouldBe "9♠"
    played(view("T♦ A♦ 9♠", "K♦ 9♦"), RulePlayer(playAces = false)) shouldBe "T♦"
  }

  test("throws off to make a void while it can ruff, and otherwise its lowest card") {
    played(view("9♠ 9♥ T♥ Q♣ A♦", "K♠ A♠")) shouldBe "9♠"
    played(view("9♠ 9♥ T♥ Q♣", "K♦ J♠")) shouldBe "Q♣"
    played(view("9♥ T♥ Q♣", "K♦ J♠")) shouldBe "9♥"
    played(view("A♥ K♥ A♣", "K♦ J♠")) shouldBe "K♥"
    played(view("A♥ K♠", "K♦ J♠")) shouldBe "A♥"
    played(view("9♠ 9♥ T♥ Q♣", "K♦ J♠"), RulePlayer(makeVoids = false)) shouldBe "9♥"
    played(view("9♥ A♣", "K♦"), RulePlayer(makeVoids = false)) shouldBe "9♥"
  }

  test("plays a playable card with any of its rules off") {
    val flag = arbitrary[Boolean]
    check(forAll(arbitrary[Long], arbitrary[Seat], flag, flag, Gen.oneOf(rules +: PlayRules.without.map(_._2))) {
      (seed, dealer, drawTrump, saveTrump, player) =>
        spyHand(player.copy(drawTrump = drawTrump, saveTrump = saveTrump), seed, dealer)._2.nonEmpty
    })
  }

  test("only looks at its hand, the trick and who called") {
    check(forAll { (seed: Long, dealer: Seat) =>
      val (_, views) = spyHand(rules, seed, dealer)
      val nothing = Knowledge(Seat.Down, Cards.empty, Vector.fill(Seat.values.size)(Cards.empty))
      views.forall(view =>
        rules.play(view) == rules.play(view.copy(knowledge = nothing, tricks = Vector.empty, rng = Random(seed)))
      )
    })
  }

  test("commands name the player to use") {
    CardPlay.named("rules") shouldBe rules
    CardPlay.named("0") shouldBe PartnerHighLow
    CardPlay.named("20") shouldBe SimulatedPlayer(20)
    Seq("rules", "0", "20").map(CardPlay.label) shouldBe Seq("RulePlayer", "PartnerHighLow", "SimulatedPlayer(20)")
  }

  test("every rule is left out once, on its own") {
    PlayRules.without.map(_._2).distinct should have size 5
    PlayRules.without.foreach((_, player) => player.productIterator.count(_ == false) shouldBe 1)
  }

  test("beats PartnerHighLow, and itself without its biggest rules") {
    def gain(other: Player) = CardPlay.compare(rules, other, RuleBidder.tuned, 1500, 1)
    Seq(PartnerHighLow, RulePlayer(drawTrump = false), RulePlayer(saveTrump = false), RulePlayer(winCheaply = false))
      .foreach { other =>
        val (points, error) = gain(other)
        points should be > 3 * error
      }
  }
