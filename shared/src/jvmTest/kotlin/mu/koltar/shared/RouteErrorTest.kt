package mu.koltar.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteErrorTest {
    @Test fun gatewayReasonsAreRead() {
        assertEquals(
            RouteError.DifferentIslands,
            RouteError.parse("""{"code":"NoRoute","message":"x","error_code":442,"reason":"different_islands"}"""),
        )
        assertEquals(
            RouteError.BlockedByClosure(listOf("c_1", "c_2")),
            RouteError.parse("""{"code":"NoRoute","error_code":442,"reason":"blocked_by_closure","closure_ids":["c_1","c_2"]}"""),
        )
        assertEquals(RouteError.OutsideCoverage, RouteError.parse("""{"error_code":442,"reason":"outside_coverage"}"""))
    }

    @Test fun plainValhallaErrorAndUnreadableBody() {
        assertEquals(
            RouteError.Other(442),
            RouteError.parse("""{"error_code":442,"error":"No path could be found for input","status_code":400}"""),
        )
        assertEquals(RouteError.Other(null), RouteError.parse("<html>Bad gateway</html>"))
        assertEquals("route.failed", RouteError.Other(null).stringKey)
    }

    @Test fun successfulAnswerIsNotAnError() {
        assertNull(RouteError.parse("""{"code":"Ok","routes":[]}"""))
    }
}
