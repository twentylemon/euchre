package org.lemon.euchre

/** One way the cards a seat can't see could lie.
  *
  * @param hands each seat's remaining hand, by `Seat.ordinal`. Empty for a seat sitting out.
  * @param rest the unseen cards nobody is playing with, in random order
  * @param weight how likely the deal is compared with the others sampled from the same view
  */
final case class SampledDeal(hands: Vector[Cards], rest: Seq[Card], weight: Double):

  /** @return whether every other seat still playing would have bid, and discarded, as it did if it bid like `bidder` */
  def fitsBidding(view: PlayView, bidder: Bidder): Boolean =
    val Auction(dealer, upCard, round, _) = view.auction

    def held(seat: Seat): Cards = hands(seat.ordinal) ++ Cards.from((view.tricks :+ view.trick).flatMap(_.cardOf(seat)))

    def bidView(seat: Seat, hand: Cards) = BidView(seat, dealer, hand, upCard, view.rng, view.auction.score(seat))

    /** The dealer's hand before the pickup, if they'd have discarded what the deal says they did. */
    def beforePickup: Option[Cards] =
      val kept = held(dealer)
      val discard = if kept.contains(upCard) then rest.head else upCard
      val withUpCard = kept + discard
      Option.when(bidder.discard(bidView(dealer, withUpCard), view.trump) == discard)(withUpCard - upCard)

    def bidsAsMade(seat: Seat, hand: Cards): Boolean =
      val bid = bidView(seat, hand)
      def called(call: Option[Call]) =
        call.exists(call =>
          call.trump == view.trump && (call.alone || seat == dealer.partner && round == 1) == view.alone
        )
      def passed(call: Option[Call]) = call.isEmpty
      val isCaller = seat == view.caller
      val beforeCaller = seat.position(dealer) < view.caller.position(dealer)
      if round == 1 then
        if isCaller then called(bidder.orderUp(bid)) else !beforeCaller || passed(bidder.orderUp(bid))
      else
        passed(bidder.orderUp(bid)) && (
          if !isCaller then !beforeCaller || passed(bidder.callTrump(bid))
          else if seat == dealer then called(Some(bidder.stickTrump(bid)))
          else called(bidder.callTrump(bid))
        )

    val others = Seat.values.filter(seat => seat != view.seat && !view.sittingOut.contains(seat))
    others.sortBy(_ != view.caller).forall(seat =>
      val dealt = if seat == dealer && round == 1 then beforePickup else Some(held(seat))
      dealt.exists(bidsAsMade(seat, _))
    )

object SampledDeal:
  private def combinations(n: Int, k: Int): Double = (0 until k).map(i => (n - i).toDouble / (k - i)).product

  /** Deals the unseen cards at random, consistently with `view.knowledge`, to the most restricted seat first. Cards a
    * seat is publicly known to hold (the dealer's up card) are dealt to it first. The dealer may have discarded the up
    * card, so they're only dealt while the seat has room for them.
    *
    * @return the deal, or none if the cards ran out for a seat
    */
  def apply(view: PlayView): Option[SampledDeal] =
    val knowledge = view.knowledge
    val others = Seat.values.filter(_ != view.seat).sortBy(knowledge.possible(_).size)
    def handSize(seat: Seat) =
      if view.sittingOut.contains(seat) then 0
      else view.hand.size - (if view.trick.cardOf(seat).isDefined then 1 else 0)
    val hands = Vector.fill(Seat.values.size)(Cards.empty).updated(view.seat.ordinal, view.hand)
    val start = Option(SampledDeal(hands, view.rng.shuffle(knowledge.unseen.toSeq), 1.0))
    others.foldLeft(start)((state, seat) =>
      state.flatMap(deal =>
        val possible = knowledge.possible(seat)
        val known = Cards.from((possible & knowledge.seen).iterator.take(handSize(seat)))
        val available = deal.rest.filter(possible.contains)
        val need = handSize(seat) - known.size
        val dealt = Cards.from(available.take(need))
        Option.when(available.size >= need)(
          SampledDeal(
            deal.hands.updated(seat.ordinal, known ++ dealt),
            view.rng.shuffle(deal.rest.filterNot(dealt.contains)),
            deal.weight * combinations(available.size, need)
          )
        )
      )
    )
