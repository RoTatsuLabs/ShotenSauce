package org.koitharu.kotatsu.scrobbling.discord.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

private const val EXPIRY_MARGIN_MS = 60_000L

/** Keeps the signed-in Discord account and hands out access tokens that are still valid. */
@Singleton
class DiscordAuth @Inject constructor(
	private val store: DiscordAccountStore,
) {

	private val refreshMutex = Mutex()

	val isSignedIn: Boolean
		get() = store.account.value != null

	val userName: String?
		get() = store.account.value?.userName

	/** The signed-in user's name (empty when unknown), or null when signed out. Emits on every change. */
	val signedInUser: Flow<String?> = store.account.map { account -> account?.userName.orEmpty().takeIf { account != null } }

	fun signIn(tokens: DiscordTokens, user: DiscordUser) {
		store.save(
			DiscordAccount(
				accessToken = tokens.accessToken,
				refreshToken = tokens.refreshToken,
				expiresAtMillis = tokens.expiresAtMillis,
				userName = user.name,
			),
		)
	}

	fun signOut() {
		store.clear()
		DiscordRpcManager.destroy()
	}

	/**
	 * Returns the stored access token, refreshing it first when it is about to expire. Returns null
	 * when nobody is signed in, when the refresh failed, or when Discord rejected the grant (the
	 * account is then signed out).
	 */
	suspend fun validAccessToken(): String? = refreshMutex.withLock {
		val account = store.account.value ?: return null
		val token = account.accessToken
		val expiresAt = account.expiresAtMillis
		if (expiresAt == 0L || System.currentTimeMillis() < expiresAt - EXPIRY_MARGIN_MS) {
			return token
		}
		val refreshToken = account.refreshToken
		if (refreshToken == null) {
			signOut()
			return null
		}
		when (val result = DiscordRpcManager.refreshTokens(refreshToken)) {
			is DiscordTokenResult.Success -> {
				store.save(
					account.copy(
						accessToken = result.tokens.accessToken,
						// Discord rotates refresh tokens; keep the old one when a response omits it.
						refreshToken = result.tokens.refreshToken ?: refreshToken,
						expiresAtMillis = result.tokens.expiresAtMillis,
					),
				)
				result.tokens.accessToken
			}

			DiscordTokenResult.Rejected -> {
				signOut()
				null
			}

			DiscordTokenResult.Failed -> null
		}
	}
}
