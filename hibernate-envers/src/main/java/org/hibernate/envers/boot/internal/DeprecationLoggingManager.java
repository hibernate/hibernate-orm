package org.hibernate.envers.boot.internal;

import static org.hibernate.internal.log.DeprecationLogging.DEPRECATION_LOGGER;

/**
 * Let's make sure we are only logging this once, rather than spamming.
 *
 * @author Steve Ebersole
 */
public class DeprecationLoggingManager {
	private static boolean logged = false;

	public static void logDeprecation() {
		if ( !logged ) {
			DEPRECATION_LOGGER.deprecatedEnvers();
			logged = true;
		}
	}

}
