package org.hibernate.testing.orm.junit;

import org.hibernate.dialect.Dialect;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Runs a [SessionFactory] test method again when it fails in a way that is known to be
/// intermittent, instead of reporting the failure.
///
/// The test must have a [SessionFactoryScope], which normally means that the
/// test class or method is annotated with [SessionFactory]. Without one, every
/// method the annotation applies to fails with an [IllegalStateException]
/// which says so, whether or not the method itself would have failed.
///
/// The dialect restriction applies to retries only. The [#condition] decides
/// whether a failure is the known one. Any other failure is reported as usual.
///
/// On a test class, the annotation applies to every test method of the class
/// and to its `@BeforeAll` and `@BeforeEach` methods. On a test method, it
/// applies to that method only.
///
/// Only the failed method is run again. `@BeforeEach` and `@AfterEach` methods
/// are not run between attempts, so the method must be safe to repeat after the
/// failure being retried. Each retry is logged as a warning.
///
/// Use [#sharedData] to restore committed data before retrying. This does
/// not reset test instance fields or any open persistence contexts.
/// A class-level [SharedDataHandling#RECREATE] rule can retry a failing
/// `@BeforeAll` only if that method is itself the [OnRetry] callback.
///
/// It is a repeatable annotation.
///
/// @see RetryCondition
/// @see RetryOnFailureGroup
///
/// @since 8.0
///
/// @author Steve Ebersole
@Inherited
@Retention( RetentionPolicy.RUNTIME )
@Target({ElementType.TYPE, ElementType.METHOD})
@Repeatable( RetryOnFailureGroup.class )
@ExtendWith( RetryOnFailureExtension.class )
public @interface RetryOnFailure {
	/// Dialect eligible for retry. By default all dialects are eligible.
	Class<? extends Dialect> dialect() default Dialect.class;

	/// Whether subtypes of [#dialect] are eligible too. When `false`, only
	/// that exact dialect class is eligible.
	boolean matchSubTypes() default true;

	/// The major version of the database which is eligible for retry, compared
	/// as [#versionMatchMode] says. By default, every version is eligible and
	/// [#minorVersion], [#microVersion] and [#versionMatchMode] are ignored.
	int majorVersion() default -1;

	/// The minor version of the database which is eligible for retry. By
	/// default, any minor version of [#majorVersion] matches.
	int minorVersion() default -1;

	/// The micro version of the database which is eligible for retry. By
	/// default, any micro version of [#minorVersion] matches.
	int microVersion() default -1;

	/// How the version of the database is compared with [#majorVersion],
	/// [#minorVersion] and [#microVersion].
	VersionMatchMode versionMatchMode() default VersionMatchMode.SAME;

	/// Preparation performed before each retry, after the delay.
	SharedDataHandling sharedData() default SharedDataHandling.NONE;

	/// Recognizes the failure to retry.
	Class<? extends RetryCondition> condition();

	/// Why the failure is expected to be intermittent.
	String reason();

	/// How many times to run the method again before reporting the failure.
	int maxRetries() default 1;

	/// How long to wait before each retry, in milliseconds.
	long delayMillis() default 0;
}
