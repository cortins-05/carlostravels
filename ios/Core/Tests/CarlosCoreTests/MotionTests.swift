import Testing

@testable import CarlosCore

@Suite struct MotionTests {
    @Test func counterEndsExactly() {
        for (from, to) in [(Int64(0), Int64(90_240)), (90_240, 0), (5, 1_000_000_000_000_001), (-300, 299)] {
            // An animation that interpolates the value, sampled up to its end.
            for step in 0...60 {
                let value = Double(from) + (Double(to) - Double(from)) * Double(step) / 60
                let shown = CountUp.display(value, target: to)
                #expect(shown >= min(from, to) && shown <= max(from, to))
            }
            #expect(CountUp.display(Double(to), target: to) == to)
            #expect(CountUp.display(Double(to) - 0.4, target: to) == to)
        }
        #expect(CountUp.display(.nan, target: 7) == 7)
        #expect(CountUp.display(50, target: 100) == 50)
    }

    @Test func staggerFitsItsTotal() {
        for count in 1...8 {
            let delays = (0..<count).map { Stagger.delay(index: $0, count: count, total: 0.9, item: 0.4) }
            #expect(delays.first == 0)
            #expect(delays == delays.sorted())
            if count > 1 { #expect(abs(delays[count - 1] + 0.4 - 0.9) < 1e-9) }
        }
        #expect(Stagger.delay(index: 3, count: 4, total: 0.3, item: 0.4) == 0)
    }

    @Test func nothingPlaysTwice() {
        var memory = MotionMemory()
        memory.added(before: ["a"], after: ["a", "b"])
        #expect(memory.isFresh("b"))
        #expect(!memory.isFresh("a"))
        memory.entered("b")
        #expect(!memory.isFresh("b"))
        // Deleted before it was ever seen.
        memory.added(before: ["a"], after: ["a", "c"])
        memory.added(before: ["a", "c"], after: ["a"])
        #expect(!memory.isFresh("c"))

        #expect(memory.shouldPlay("route"))
        memory.markPlayed("route")
        #expect(!memory.shouldPlay("route"))
        memory.startVisit()
        #expect(memory.shouldPlay("route"))

        #expect(memory.previousTotal("t", current: 10) == 10)
        memory.showTotal("t", 10)
        #expect(memory.previousTotal("t", current: 25) == 10)
    }

    @Test func disabledShowsFinalStates() {
        var memory = MotionMemory()
        memory.enabled = false
        memory.added(before: [], after: ["a"])
        memory.showTotal("t", 1)
        #expect(!memory.isFresh("a"))
        #expect(!memory.shouldPlay("route"))
        #expect(memory.previousTotal("t", current: 9) == 9)
    }

    @Test func routeGrowsInOrder() {
        let points = [GeoPoint(lat: 0, lng: 0), GeoPoint(lat: 0, lng: 1), GeoPoint(lat: 3, lng: 1)]
        let route = RouteReveal(points: points)
        #expect(route.arrival(0) == 0)
        #expect(route.arrival(1) == 0.25)
        #expect(route.arrival(2) == 1)
        #expect(route.path(0) == [points[0], points[0]])
        #expect(route.path(0.5) == [points[0], points[1], GeoPoint(lat: 1, lng: 1)])
        #expect(route.path(1) == points)
        #expect(route.path(2) == points)
        #expect(RouteReveal(points: []).path(0.5) == [])
        #expect(RouteReveal(points: [points[0], points[0]]).path(0.5) == [points[0], points[0]])
    }
}
