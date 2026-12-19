package jp.awabi2048.cccontent.features.npc.menu

import net.luckperms.api.model.user.User
import net.luckperms.api.query.QueryOptions

object BrewerEligibility {
    /** LuckPerms resolves active direct/inherited memberships using the player's current context. */
    fun isEligible(user: User, queryOptions: QueryOptions): Boolean =
        user.getInheritedGroups(queryOptions).any { it.name.equals("brewer", ignoreCase = true) }
}
