package jp.awabi2048.cccontent

import jp.awabi2048.cccontent.features.npc.menu.BrewerEligibility
import net.luckperms.api.model.group.Group
import net.luckperms.api.model.user.User
import net.luckperms.api.query.QueryOptions
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy

class BrewerEligibilityTest {
    private inline fun <reified T> stub(crossinline call: (String, Array<out Any?>?) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args -> call(method.name, args) } as T

    private fun options(): QueryOptions = stub { name, _ -> error("Unexpected QueryOptions call: $name") }
    private fun group(value: String): Group = stub { name, _ ->
        when (name) { "getName" -> value; else -> error("Unexpected Group call: $name") }
    }
    private fun user(current: QueryOptions, memberships: List<String>): User = stub { name, args ->
        when (name) {
            "getInheritedGroups" -> {
                assertSame(current, args!![0], "Use current player context for membership resolution")
                memberships.map(::group)
            }
            "getPrimaryGroup" -> error("Primary group must not decide eligibility")
            else -> error("Unexpected User call: $name")
        }
    }
    @Test fun adminWithBrewerMembershipCanDonate() {
        val q = options()
        assertTrue(BrewerEligibility.isEligible(user(q, listOf("admin", "brewer")), q))
    }
    @Test fun inheritedBrewerMembershipCanDonate() {
        val q = options()
        assertTrue(BrewerEligibility.isEligible(user(q, listOf("staff", "profession", "brewer", "default")), q))
    }
    @Test fun adminWithoutBrewerMembershipCannotDonate() {
        val q = options()
        assertFalse(BrewerEligibility.isEligible(user(q, listOf("admin", "default")), q))
    }
    @Test fun noMatchingActiveContextOrExpiredMembershipCannotDonate() {
        val q = options()
        // LuckPerms supplies only memberships active under q; absent brewer must never be inferred.
        assertFalse(BrewerEligibility.isEligible(user(q, emptyList()), q))
    }
    @Test fun membershipNamesAreCaseInsensitive() {
        val q = options()
        assertTrue(BrewerEligibility.isEligible(user(q, listOf("Brewer")), q))
    }
}
