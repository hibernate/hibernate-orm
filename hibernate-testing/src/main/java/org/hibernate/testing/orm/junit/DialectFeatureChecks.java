package org.hibernate.testing.orm.junit;

import org.hibernate.cfg.JdbcSettings;
import org.hibernate.dialect.aggregate.spi.FunctionalDependencyAnalysisSupport;
import org.hibernate.dialect.function.spi.WindowFunctionSupport;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.PessimisticLockScope;
import org.hibernate.DuplicateMappingException;
import org.hibernate.MappingException;
import org.hibernate.ScrollMode;
import org.hibernate.Timeouts;
import org.hibernate.boot.SessionFactoryBuilder;
import org.hibernate.boot.internal.MetadataBuilderImpl;
import org.hibernate.boot.query.internal.NamedProcedureCallDefinitionImpl;
import org.hibernate.boot.model.FunctionContributions;
import org.hibernate.boot.model.FunctionContributor;
import org.hibernate.boot.model.IdentifierGeneratorDefinition;
import org.hibernate.boot.model.NamedEntityGraphDefinition;
import org.hibernate.boot.model.TypeContributions;
import org.hibernate.boot.model.TypeContributor;
import org.hibernate.boot.model.TypeDefinition;
import org.hibernate.boot.model.TypeDefinitionRegistry;
import org.hibernate.boot.model.convert.spi.ConverterAutoApplyHandler;
import org.hibernate.boot.model.convert.spi.ConverterDescriptor;
import org.hibernate.boot.model.convert.spi.ConverterRegistry;
import org.hibernate.boot.model.convert.spi.RegisteredConversion;
import org.hibernate.boot.model.internal.AnnotatedClassType;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.naming.ObjectNameNormalizer;
import org.hibernate.boot.model.relational.AuxiliaryDatabaseObject;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.models.spi.GlobalRegistrations;
import org.hibernate.boot.models.xml.spi.PersistenceUnitMetadata;
import org.hibernate.boot.query.NamedHqlQueryDefinition;
import org.hibernate.boot.query.NamedNativeQueryDefinition;
import org.hibernate.boot.query.NamedProcedureCallDefinition;
import org.hibernate.boot.query.NamedResultSetMappingDescriptor;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.boot.spi.EffectiveMappingDefaults;
import org.hibernate.boot.spi.InFlightMetadataCollector;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.boot.spi.MetadataBuildingOptions;
import org.hibernate.boot.spi.NaturalIdUniqueKeyBinder;
import org.hibernate.boot.spi.PropertyData;
import org.hibernate.boot.spi.SecondPass;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.community.dialect.AltibaseDialect;
import org.hibernate.community.dialect.CUBRIDDialect;
import org.hibernate.community.dialect.DerbyDialect;
import org.hibernate.community.dialect.FirebirdDialect;
import org.hibernate.community.dialect.GaussDBDialect;
import org.hibernate.community.dialect.HANALegacyDialect;
import org.hibernate.community.dialect.InformixDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.community.dialect.TiDBDialect;
import org.hibernate.dialect.CockroachDialect;
import org.hibernate.dialect.generated.spi.GeneratedValuesSupport;
import org.hibernate.dialect.identifier.spi.IdentifierHelperBuildRequest;
import org.hibernate.dialect.sql.ast.spi.CteSupport;
import org.hibernate.dialect.sql.ast.spi.MutationKind;
import org.hibernate.dialect.sql.ast.spi.MutationSyntaxCapability;
import org.hibernate.dialect.sql.ast.spi.ValuesListSupport;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.lock.spi.LockingSupport.MutationLocking;
import org.hibernate.engine.jdbc.Size;
import org.hibernate.engine.jdbc.env.spi.IdentifierHelperBuilder;
import org.hibernate.engine.jdbc.env.spi.IdentifierCaseStrategy;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.engine.jdbc.env.spi.JdbcMetadata;
import org.hibernate.engine.jdbc.env.spi.NameQualifierSupport;
import org.hibernate.testing.DialectChecks;
import org.hibernate.dialect.aggregate.spi.AggregateComponentReadRequest;
import org.hibernate.dialect.array.spi.ArraySupport;
import org.hibernate.dialect.constraint.spi.CheckConstraintPlacement;
import org.hibernate.dialect.sql.ast.spi.DmlTargetColumnQualifierSupport;
import org.hibernate.dialect.sql.ast.spi.NullOrderingSupport;
import org.hibernate.dialect.sql.ast.spi.SetOperationSupport;
import org.hibernate.dialect.sql.ast.spi.SubquerySupport;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.HANADialect;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.type.spi.NationalizationSupport;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.jdbc.spi.PostgreSQLDriverKind;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.dialect.SybaseDialect;
import org.hibernate.dialect.jdbc.spi.SybaseDriverKind;
import org.hibernate.dialect.type.spi.TimeZoneSupport;
import org.hibernate.query.sqm.SetOperator;
import org.hibernate.dialect.lock.PessimisticLockStyle;
import org.hibernate.dialect.lock.spi.ConnectionLockTimeoutStrategy;
import org.hibernate.dialect.lock.spi.FollowOnLockingRequest;
import org.hibernate.dialect.lock.spi.LockTimeoutType;
import org.hibernate.dialect.lock.spi.LockingSqlRewriteResult;
import org.hibernate.dialect.lock.spi.OuterJoinLockingType;
import org.hibernate.dialect.lock.spi.PessimisticLockKind;
import org.hibernate.engine.spi.FilterDefinition;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.jpa.boot.spi.PersistenceUnitCallbackDefinition;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.FetchProfile;
import org.hibernate.mapping.Join;
import org.hibernate.mapping.MappedSuperclass;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Table;
import org.hibernate.metamodel.CollectionClassification;
import org.hibernate.metamodel.mapping.DiscriminatorType;
import org.hibernate.metamodel.mapping.internal.SqlTypedMappingImpl;
import org.hibernate.metamodel.spi.EmbeddableInstantiator;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.named.spi.NamedObjectRepository;
import org.hibernate.query.sqm.function.SqmFunctionDescriptor;
import org.hibernate.query.sqm.function.SqmFunctionRegistry;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.sql.ast.internal.ParameterMarkerStrategyStandard;
import org.hibernate.sql.spi.StringBuilderSqlAppender;
import org.hibernate.testing.DialectTestSupport;
import org.hibernate.testing.boot.BootstrapContextImpl;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.Type;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.StringJavaType;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.VarcharJdbcType;
import org.hibernate.type.descriptor.sql.spi.DdlTypeRegistry;
import org.hibernate.type.internal.BasicTypeImpl;
import org.hibernate.type.spi.TypeConfiguration;
import org.hibernate.usertype.CompositeUserType;
import org.hibernate.usertype.UserType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.mockito.Mockito;

/**
 * Container class for different implementation of the {@link DialectFeatureCheck} interface.
 *
 * @author Hardy Ferentschik
 * @author Steve Ebersole
 * @author Yoobin Yoon
 */
abstract public class DialectFeatureChecks {

	public static class PreservesTrailingZeroBytes implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.preservesTrailingZeroBytes();
		}
	}

	public static class SupportsKeyRotation implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getKeyRotationSupport() != null;
		}
	}

	public static class SupportsNullablePartitionKey implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return !dialect.addPartitionKeyToPrimaryKey();
		}
	}
	public static FollowOnLockingRequest followOnLockingProbe() {
		return new FollowOnLockingRequest(
				"select distinct 1",
				new FollowOnLockingRequest.StatementShape( true, false, false, false ),
				FollowOnLockingRequest.Pagination.NONE,
				PessimisticLockKind.UPDATE,
				Timeouts.WAIT_FOREVER,
				PessimisticLockScope.NORMAL,
				LockingSqlRewriteResult.Outcome.APPLIED
		);
	}

	public static class SupportsSequences implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getSequenceSupport().supportsSequences();
		}
	}

	public static class RowLevelSecurity implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getRowLevelSecurity().supportsRowLevelSecurity();
		}
	}

	public static class SupportsExpectedLobUsagePattern implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return new DialectChecks.SupportsExpectedLobUsagePattern().isMatch( dialect );
		}
	}

	public static class SupportsLobValueChangePropagation implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return new DialectChecks.SupportsLobValueChangePropagation().isMatch( dialect );
		}
	}

	/**
	 * Does the database support nationalized data in any form
	 */
	public static class SupportsNationalizedData implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getNationalizationSupport() != NationalizationSupport.UNSUPPORTED;
		}
	}

	/**
	 * Does the database specifically support the explicit nationalized data types
	 */
	public static class SupportsNationalizedDataTypes implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getNationalizationSupport() == NationalizationSupport.EXPLICIT;
		}
	}

	public static class SupportsNamedEnum implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return definesDdlType( dialect, SqlTypes.NAMED_ENUM );
		}
	}

	public static class SupportPooledSequences implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getSequenceSupport().supportsPooledSequences();
		}
	}

	public static class SupportStablePooledSequences implements DialectFeatureCheck {

		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getSequenceSupport().supportsPooledSequences()
					// Oracle RAC caches sequence values for every connection when retrieved, so the sequence values
					// might jump forward by a factor of the amount of current connections to the database => unstable
					&& (!(dialect instanceof OracleDialect) || !DialectContext.isOracleRAC());
		}
	}

	public static class SupportPooledOptimizer implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return !"none".equals( dialect.getDefaultProperties().get( MappingSettings.PREFERRED_POOLED_OPTIMIZER ) );
		}
	}

	public static class SupportsJdbcEscapes implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return !(dialect instanceof SpannerPostgreSQLDialect || dialect instanceof SpannerDialect
					|| dialect instanceof CUBRIDDialect);
		}
	}

	public static class SupportsNumericPrimaryKey implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return !(dialect instanceof SpannerPostgreSQLDialect);
		}
	}

	public static class SupportsFunctionalDependencyAnalysis implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getFunctionalDependencyAnalysisSupport() != FunctionalDependencyAnalysisSupport.NONE;
		}
	}

	public static class SupportsAllQuantifiedSubqueriesWithComparison implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return !(dialect instanceof SpannerPostgreSQLDialect);
		}
	}

	public static class UsesInputStreamToInsertBlob implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLobSupport().useInputStreamToInsertBlob();
		}
	}

	public static class SupportsIdentityColumns implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			if ( dialect instanceof SpannerPostgreSQLDialect || dialect instanceof SpannerDialect ) {
				// Spanner supports identity columns but it doesn't support returning integer type since
				// Spanner supports only bit reversed positive.
				return false;
			}
			return dialect.getIdentityColumnSupport().supportsIdentityColumns();
		}
	}

	public static class SupportsBatchIdentityReturn implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return new SupportsIdentityColumns().apply( dialect )
				&& (dialect.getGeneratedValuesSupport().getCapabilities().contains( GeneratedValuesSupport.Capability.INSERT_RETURNING )
				|| dialect.getGeneratedValuesSupport().getCapabilities().contains( GeneratedValuesSupport.Capability.ARBITRARY_GENERATED_KEYS )
					|| "true".equals( dialect.getDefaultProperties().get( JdbcSettings.USE_GET_GENERATED_KEYS ) ));
		}
	}

	public static class SupportsTemporaryTableIdentity implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLocalTemporaryTableStrategy() != null
				&& dialect.getLocalTemporaryTableStrategy().supportsTemporaryTablePrimaryKey()
				|| dialect.getGlobalTemporaryTableStrategy() != null
					&& dialect.getGlobalTemporaryTableStrategy().supportsTemporaryTablePrimaryKey()
				// Persistent tables definitely support identity
				|| dialect.getLocalTemporaryTableStrategy() == null
					&& dialect.getGlobalTemporaryTableStrategy() == null;
		}
	}

	public static class SupportsColumnCheck implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getCheckConstraintSupport().supports( org.hibernate.dialect.constraint.spi.CheckConstraintPlacement.ANONYMOUS_COLUMN );
		}
	}

	public static class SupportsTableCheck implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getCheckConstraintSupport().supports( org.hibernate.dialect.constraint.spi.CheckConstraintPlacement.TABLE );
		}
	}

	public static class SupportsCheckConstraints implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getCheckConstraintSupport().supports( CheckConstraintPlacement.ANONYMOUS_COLUMN )
					|| dialect.getCheckConstraintSupport().supports( CheckConstraintPlacement.NAMED_COLUMN )
					|| dialect.getCheckConstraintSupport().supports( CheckConstraintPlacement.TABLE );
		}
	}

	public static class SupportsNoColumnInsert implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return !( dialect instanceof HANADialect
					|| dialect instanceof HANALegacyDialect
					|| dialect instanceof SpannerDialect );
		}
	}

	public static class SupportsResultSetPositioningOnForwardOnlyCursorCheck implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return DialectTestSupport.supportsResultSetPositioningOnForwardOnlyCursor( dialect );
		}
	}

	public static class SupportsConcurrentTransactions implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// Currently Spanner Emulator doesn't allow concurrent modifications
			return !(dialect instanceof SpannerPostgreSQLDialect || dialect instanceof SpannerDialect);
		}
	}

	public static class SupportSelectPreviousSequence implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			try {
				dialect.getSequenceSupport().getSelectSequencePreviousValString( "" );
				return true;
			}
			catch (RuntimeException e) {
				return false;
			}
		}
	}

	public static class SupportsCascadeDeleteCheck implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getForeignKeySupport().supportsOnDeleteAction( org.hibernate.annotations.OnDeleteAction.CASCADE );
		}
	}

	public static class SupportsCircularCascadeDeleteCheck implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			if ( dialect instanceof org.hibernate.dialect.MySQLDialect mysqlDialect
					&& mysqlDialect.isForeignKeysInServer() ) {
				// The server-level foreign key implementation used when
				// innodb_native_foreign_keys=OFF does not support circular cascade deletes
				return false;
			}
			return switch ( dialect.getClass().getSimpleName() ) {
				case "SQLServerDialect", "SQLServerLegacyDialect", "SpannerDialect",
						"TeradataDialect", "SingleStoreDialect", "TimesTenDialect" -> false;
				default -> true;
			};
		}
	}

	public static class SupportsUnboundedLobLocatorMaterializationCheck implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return new DialectChecks.SupportsUnboundedLobLocatorMaterializationCheck().isMatch( dialect );
		}
	}

	public static class SupportsSubqueryAsLeftHandSideInPredicate implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getSubquerySupport().supports( SubquerySupport.Feature.IN_PREDICATE_LHS );
		}
	}

	public static class SupportsUnionInSubquery implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getSetOperationSupport()
					.supports( SetOperationSupport.Capability.UNION_IN_SUBQUERY );
		}
	}

	public static class SupportLimitCheck implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLimitHandler().supportsLimit();
		}
	}

	public static class SupportLimitAndOffsetCheck implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLimitHandler().supportsLimit() && dialect.getLimitHandler().supportsLimitOffset();
		}
	}

	public static class HasSelfReferentialForeignKeyBugCheck implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getForeignKeySupport().requiresSelfReferentialForeignKeyNullification();
		}
	}

	public static class SupportsRowValueConstructorSyntaxCheck implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect instanceof HANADialect
				|| dialect instanceof CockroachDialect
				|| dialect instanceof MySQLDialect
				|| dialect instanceof PostgreSQLDialect;
		}
	}

	public static class SupportsJdbcDriverProxying implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return !( dialect instanceof DB2Dialect
					|| dialect instanceof DerbyDialect
					|| dialect instanceof SpannerPostgreSQLDialect
					|| dialect instanceof FirebirdDialect );
		}
	}

	/// @deprecated Use the effective factory's TransactionConcurrency instead.
	@Deprecated(since = "8.0")
	public static class DoesReadCommittedCauseWritersToBlockReadersCheck implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return DialectTestSupport.doesReadCommittedCauseWritersToBlockReaders( dialect );
		}
	}

	/// @deprecated Use the effective factory's TransactionConcurrency instead.
	@Deprecated(since = "8.0")
	public static class DoesRepeatableReadCauseReadersToBlockWritersCheck implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return DialectTestSupport.doesRepeatableReadCauseReadersToBlockWriters( dialect );
		}
	}

	public static class SupportsExistsInSelectCheck implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getSubquerySupport().supports( SubquerySupport.Feature.EXISTS_IN_SELECT );
		}
	}

	public static class SupportsLobValueChangePropogation implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return new DialectChecks.SupportsLobValueChangePropagation().isMatch( dialect );
		}
	}

	public static class SupportsLockTimeouts implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLockingSupport().getMetadata().getLockTimeoutType( Timeouts.ONE_SECOND ) != LockTimeoutType.NONE;
		}
	}

	/**
	 * Whether a plain read returns the last committed state of a row without waiting
	 * for a concurrent uncommitted write, as on databases with multiversion reads.
	 *
	 * @deprecated Inspect the factory JdbcEnvironment TransactionConcurrency and
	 * require a known NONE result for WRITE to READ. This legacy dialect-only
	 * check conservatively returns false because it has no resolved configuration.
	 */
	@Deprecated(since = "8.0")
	public static class ReadsDoNotWaitForUncommittedWrites implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// A dialect-only check cannot establish configuration-dependent behavior.
			// Tests should inspect the factory's TransactionConcurrency instead.
			return false;
		}
	}

	public static class SupportsNoWait implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLockingSupport()
					.getMetadata()
					.getLockTimeoutType( Timeouts.NO_WAIT ) != LockTimeoutType.NONE;
		}
	}

	public static class SupportsRealQueryLockTimeouts implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			final LockTimeoutType lockTimeoutType = dialect
					.getLockingSupport()
					.getMetadata()
					.getLockTimeoutType( Timeouts.ONE_SECOND );
			return lockTimeoutType == LockTimeoutType.QUERY;
		}
	}

	public static class SupportsConnectionLockTimeouts implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getLockingSupport().getConnectionLockTimeoutStrategy().getSupportedLevel()
				!= ConnectionLockTimeoutStrategy.Level.NONE;
		}
	}

	public static class SupportsExtendedConnectionLockTimeouts implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getLockingSupport().getConnectionLockTimeoutStrategy().getSupportedLevel()
				== ConnectionLockTimeoutStrategy.Level.EXTENDED;
		}
	}

	public static class SupportsBackwardsScrollableResultSets implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.defaultScrollMode() != ScrollMode.FORWARD_ONLY;
		}
	}

	public static class SupportsSelectLocking implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			final PessimisticLockStyle lockStyle = dialect
					.getLockingSupport()
					.getMetadata()
					.getPessimisticLockStyle();
			return lockStyle != PessimisticLockStyle.NONE;
		}
	}

	public static class SupportsSkipLocked implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLockingSupport().getMetadata().getLockTimeoutType( Timeouts.SKIP_LOCKED ) != LockTimeoutType.NONE;
		}
	}

	public static class SupportNoWait implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLockingSupport().getMetadata().getLockTimeoutType( Timeouts.NO_WAIT ) != LockTimeoutType.NONE;
		}
	}

	public static class SupportsWait implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLockingSupport().getMetadata().getLockTimeoutType( Timeouts.ONE_SECOND ) != LockTimeoutType.NONE;
		}
	}

	public static class SupportsLockingJoins implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLockingSupport().getMetadata().getOuterJoinLockingType() == OuterJoinLockingType.FULL
				|| dialect.getLockingSupport().getMetadata().getOuterJoinLockingType() == OuterJoinLockingType.IDENTIFIED;
		}
	}

	public static class DoubleQuoteQuoting implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return '\"' == dialect.openQuote() && '\"' == dialect.closeQuote();
		}
	}

	public static class SupportSchemaCreation implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getNamespaceSupport().canCreateSchema();
		}
	}

	public static class SupportCatalogCreation implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getNamespaceSupport().canCreateCatalog();
		}
	}

	public static class SupportsDropSchemaIfExists implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			final var namespaceSupport = dialect.getNamespaceSupport();
			return namespaceSupport.canCreateSchema()
					&& java.util.Arrays.stream( namespaceSupport.getDropSchemaCommands( "hibernate_test_schema" )
				).anyMatch( command -> command.toLowerCase( java.util.Locale.ROOT ).contains( "if exists" ) );
		}
	}

	public static class SupportsCreateSchemaIfNotExists implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			final var namespaceSupport = dialect.getNamespaceSupport();
			return namespaceSupport.canCreateSchema()
					&& java.util.Arrays.stream( namespaceSupport.getCreateSchemaCommands( "hibernate_test_schema" )
				).anyMatch( command -> command.toLowerCase( java.util.Locale.ROOT ).contains( "if not exists" ) );
		}
	}

	public static class SupportAlterColumnType implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return DialectTestSupport.supportsAlterColumnType( dialect );
		}
	}

	public static class SupportFollowOnLocking implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLockingSupport().getFollowOnLockingPolicy().useFollowOnLocking(
					followOnLockingProbe()
			);
		}
	}

	public static class SupportPartitionBy implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getWindowFunctionSupport()
					.supports( WindowFunctionSupport.Feature.PARTITION_BY );
		}
	}

	public static class SupportDropConstraints implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return DialectTestSupport.dropsConstraintsExplicitly( dialect );
		}
	}

	public static class SupportNullPrecedence implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getNullOrderingSupport()
					.supports( NullOrderingSupport.Capability.NULLS_FIRST_LAST );
		}
	}

	public static class SupportsPadWithChar implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return !( dialect instanceof DerbyDialect );
		}
	}

	public static class SupportsGroupByRollup implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect instanceof DB2Dialect
				|| dialect instanceof OracleDialect
				|| (dialect instanceof PostgreSQLDialect && !(dialect instanceof SpannerPostgreSQLDialect))
				|| dialect instanceof SQLServerDialect
				|| dialect instanceof DerbyDialect
				|| dialect instanceof MySQLDialect && !(dialect instanceof TiDBDialect)
				|| dialect instanceof MariaDBDialect
				|| dialect instanceof CUBRIDDialect;
		}
	}

	public static class SupportsGroupByGroupingSets implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect instanceof DB2Dialect
				|| dialect instanceof OracleDialect
				|| (dialect instanceof PostgreSQLDialect && !(dialect instanceof SpannerPostgreSQLDialect))
				|| dialect instanceof SQLServerDialect;
		}
	}

	public static class SupportsTimezoneTypes implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getTimeZoneSupport() == TimeZoneSupport.NATIVE;
		}
	}

	public static class SupportsOffsetInSubquery implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getSubquerySupport().supports( SubquerySupport.Feature.OFFSET );
		}
	}

	/// Whether the rows of a query can be numbered, either by a window function,
	/// or by a native function.
	public static class SupportsRowNumbering implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getWindowFunctionSupport().supports( WindowFunctionSupport.Feature.WINDOW_FUNCTIONS )
				|| definesFunction( dialect, "rownum" );
		}
	}

	public static class SupportsWithTies implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getFetchClauseSupport().supports( FetchClauseType.ROWS_WITH_TIES )
				|| dialect.getWindowFunctionSupport()
						.supports( WindowFunctionSupport.Feature.WINDOW_FUNCTIONS );
		}
	}

	public static class SupportsUnion implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getSetOperationSupport().supports( SetOperator.UNION_ALL );
		}
	}

	public static class SupportsCharCodeConversion implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// Derby doesn't support the `ASCII` or `CHR` functions
			return !( dialect instanceof DerbyDialect || dialect instanceof SpannerPostgreSQLDialect);
		}
	}

	public static class SupportsReplace implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// Derby doesn't support the `REPLACE` function
			return !( dialect instanceof DerbyDialect );
		}
	}

	public static class SupportsRepeat implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// Derby doesn't support the `REPEAT` function
			return !( dialect instanceof DerbyDialect );
		}
	}

	public static class SupportsCteInsertStrategy implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			if ( dialect instanceof GaussDBDialect g && g.isMMode() ) {
				// M mode lacks RETURNING (single-node only), so the CTE-based insert
				// strategy (with t as (insert ... returning) select) is unavailable; the
				// dialect falls back to LocalTemporaryTableInsertStrategy, whose ID-allocation
				// semantics differ (it consumes reserved HiLo/Pooled IDs rather than opening a
				// new segment), so the CTE-insert tests don't apply. A mode keeps CTE insert.
				return false;
			}
			return (dialect instanceof PostgreSQLDialect && !(dialect instanceof SpannerPostgreSQLDialect))
				|| dialect instanceof DB2Dialect
				|| dialect instanceof GaussDBDialect;
		}
	}

	public static class NotGaussDBMMode implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// GaussDB M mode (MySQL-compatible) folds unquoted identifiers to lowercase on
			// CREATE SEQUENCE, yet treats nextval()'s string argument as case-sensitive, so the
			// dialect must render unquoted sequence names in lowercase to match. Tests that assert
			// mixed-case sequence names (e.g. catalog/schema qualifier-substitution checks) cannot
			// hold in M mode. A mode (Oracle-compatible) and every other dialect are unaffected.
			return !( dialect instanceof GaussDBDialect g && g.isMMode() );
		}
	}

	public static class SupportsTemporaryTable implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLocalTemporaryTableStrategy() != null || dialect.getGlobalTemporaryTableStrategy() != null;
		}
	}

	public static class SupportsLocalTemporaryTable implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLocalTemporaryTableStrategy() != null;
		}
	}

	public static class SupportsGlobalTemporaryTable implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getGlobalTemporaryTableStrategy() != null;
		}
	}

	public static class SupportsLocalTemporaryTableIdentity implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getIdentityColumnSupport().supportsIdentityColumns()
				&& dialect.getLocalTemporaryTableStrategy() != null
				&& dialect.getLocalTemporaryTableStrategy().supportsTemporaryTablePrimaryKey();
		}
	}

	public static class SupportsGlobalTemporaryTableIdentity implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getIdentityColumnSupport().supportsIdentityColumns()
				&& dialect.getGlobalTemporaryTableStrategy() != null
				&& dialect.getGlobalTemporaryTableStrategy().supportsTemporaryTablePrimaryKey();
		}
	}

	public static class SupportsValuesListForInsert implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getValuesListSupport().supports( ValuesListSupport.Context.INSERT );
		}
	}

	public static class SupportsFormat implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			try {
				dialect.getTemporalFormatSupport().appendFormat( new StringBuilderSqlAppender(), "" );
				return true;
			}
			catch (Exception ex) {
				return false;
			}
		}
	}

	public static class SupportsDateTimeTruncation implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			if (dialect instanceof AltibaseDialect
				|| dialect instanceof DerbyDialect
				|| dialect instanceof FirebirdDialect
				|| dialect instanceof InformixDialect) {
				return false;
			}
			try {
				dialect.getTemporalFormatSupport().appendFormat( new StringBuilderSqlAppender(), "" );
				return true;
			}
			catch (Exception ex) {
				return false;
			}
		}
	}

	public static class SupportsOrderByInSubquery implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getSubquerySupport().supports( SubquerySupport.Feature.ORDER_BY );
		}
	}

	public static class SupportsOrderByInCorrelatedSubquery implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getSubquerySupport().supports( SubquerySupport.Feature.ORDER_BY )
				// HANA doesn't support 'order by' in correlated subqueries
				&& !( dialect instanceof HANADialect );
		}
	}

	public static class CurrentTimestampHasMicrosecondPrecision implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getTypeSizingProfile().defaultTimestampPrecision() >= 6
				&& !( dialect instanceof MySQLDialect ); // For MySQL you have to explicitly ask for microseconds
		}
	}

	public static class UsesStandardCurrentTimestampFunction implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getCurrentTemporalSupport().usesStandardCurrentTimestampFunction();
		}
	}

	public static class ForceLobAsLastValue implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getLobSupport().forceLobAsLastValue();
		}
	}

	public static class SupportsStringAggregation implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect instanceof H2Dialect
				|| dialect instanceof HSQLDialect
				|| dialect instanceof MySQLDialect
				|| dialect instanceof PostgreSQLDialect
				|| dialect instanceof HANADialect
				|| dialect instanceof CockroachDialect
				|| dialect instanceof DB2Dialect
				|| dialect instanceof OracleDialect
				|| dialect instanceof SpannerDialect
				|| dialect instanceof SQLServerDialect;
		}
	}

	public static class SupportsInverseDistributionFunctions implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "percentile_disc" );
		}
	}

	public static class SupportsHypotheticalSetFunctions implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "percent_rank" );
		}
	}

	public static class SupportsWindowFunctions implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// Derby doesn't really support window functions, only row_number()
			return dialect.getWindowFunctionSupport()
					.supports( WindowFunctionSupport.Feature.WINDOW_FUNCTIONS )
				&& !( dialect instanceof DerbyDialect );
		}
	}

	public static class SupportsWindowFrames implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getWindowFunctionSupport()
					.supports( WindowFunctionSupport.Feature.ROWS_FRAME );
		}
	}

	public static class SupportsFilterClause implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect instanceof PostgreSQLDialect;
		}
	}

	public static class SupportsSubqueryInOnClause implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// TiDB and CUBRID do not support subqueries in an ON condition
			return !( dialect instanceof TiDBDialect || dialect instanceof CUBRIDDialect );
		}
	}

	public static class SupportsLateralOrSubqueryInOnClause implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// without lateral, a lateral join is emulated with a subquery in the ON condition
			return dialect.getSubquerySupport().supports( SubquerySupport.Feature.LATERAL )
					|| new SupportsSubqueryInOnClause().apply( dialect );
		}
	}

	public static class SupportsAtChangesetJoin implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// with atChangeset(), the default audit strategy restricts
			// a joined audit table with a subquery in the ON condition
			return new SupportsSubqueryInOnClause().apply( dialect );
		}
	}

	public static class SupportsCorrelatedAttributeJoin implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// the ON condition of such a join can refer to the enclosing query,
			// which CUBRID and Altibase do not allow
			return !( dialect instanceof CUBRIDDialect || dialect instanceof AltibaseDialect );
		}
	}

	public static class SupportsOuterReferenceInOnClause implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// CUBRID does not allow a reference to an enclosing query in an ON condition
			return !( dialect instanceof CUBRIDDialect );
		}
	}

	public static class SupportsFullJoin implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// Derby and CUBRID do not support FULL [OUTER] JOIN
			// GaussDB M mode (MySQL-compatible) does not support FULL JOIN; skip the test rather
			// than fail on the rendered `full join` syntax error. A mode (openGauss PG kernel)
			// supports it.
			return !( dialect instanceof DerbyDialect || dialect instanceof CUBRIDDialect )
					&& !( dialect instanceof GaussDBDialect g && g.isMMode() );
		}
	}

	public static class SupportsMicroSecondPrecision implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getTypeSizingProfile().maxTimestampPrecision() >= 6;
		}
	}

	public static class SupportsTimestampPrecision0 implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return declaresTimestampPrecision( dialect, 0 );
		}
	}

	public static class SupportsTimestampPrecision3 implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return declaresTimestampPrecision( dialect, 3 )
					|| dialect.getTypeSizingProfile().defaultTimestampPrecision() == 3;
		}
	}

	/// Whether the timestamp DDL type carries the requested precision, rather than ignoring it.
	private static boolean declaresTimestampPrecision(Dialect dialect, int precision) {
		final var typeConfiguration = getFunctionContributions( dialect ).typeConfiguration;
		final var ddlTypeRegistry = typeConfiguration.getDdlTypeRegistry();
		return ddlTypeRegistry.getDescriptor( SqlTypes.TIMESTAMP )
				.getTypeName(
						Size.precision( precision ),
						typeConfiguration.getBasicTypeRegistry().resolve( StandardBasicTypes.TIMESTAMP ),
						ddlTypeRegistry
				)
				.contains( String.valueOf( precision ) );
	}

	public static class SupportsNestedJoinGroups implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// CUBRID accepts a parenthesized joined table as a from item, but not as the right
			// operand of a join, and an outer join of such a group cannot be flattened into a
			// sequence of joins without changing which rows are null-extended
			return !( dialect instanceof CUBRIDDialect );
		}
	}

	public static class NoAutoQuotingEnabled implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			final var keywords = dialect.getKeywordSupport().getKeywords();
			if ( keywords.isEmpty() ) {
				return true;
			}
			final var jdbcMetadata = Mockito.mock( JdbcMetadata.class );
			Mockito.when( jdbcMetadata.getUnquotedIdentifierCaseStrategy() )
					.thenReturn( IdentifierCaseStrategy.UPPER );
			Mockito.when( jdbcMetadata.getQuotedIdentifierCaseStrategy() )
					.thenReturn( IdentifierCaseStrategy.MIXED );
			Mockito.when( jdbcMetadata.getSqlKeywords() ).thenReturn( Set.of() );
			final var builder = IdentifierHelperBuilder.from( Mockito.mock( JdbcEnvironment.class ) );
			// what the default configuration seeds; a dialect that wants auto-quoting turns it back on
			builder.setAutoQuoteKeywords( false );
			final var helper = dialect.getIdentifierSupport().buildIdentifierHelper(
					new IdentifierHelperBuildRequest(
							builder,
							jdbcMetadata,
							dialect.getKeywordSupport(),
							NameQualifierSupport.BOTH
					)
			);
			return !helper.toIdentifier( keywords.iterator().next() ).isQuoted();
		}
	}

	public static class SupportsExceptAll implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getSetOperationSupport().supports( SetOperator.EXCEPT_ALL );
		}
	}

	public static class SupportsListagg implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "listagg" );
		}
	}

	public static class SupportsMedian implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "median" );
		}
	}

	public static class SupportsExtractDayOfWeekYearMonth implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return !( dialect instanceof InformixDialect );
		}
	}

	public static class SupportsReturningIntoInsert implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getCteSupport().supports( CteSupport.MutationFeature.RETURNING_INTO_INSERT );
		}
	}

	public static class SupportsMutationLocking implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			// These tests require a blocking lock. A range hint can instead
			// validate the read at commit and abort the transaction on conflict.
			final var strategy = dialect.getLockingSupport().getMutationLocking( MutationKind.UPDATE );
			return strategy != MutationLocking.NONE && strategy != MutationLocking.STATEMENT_HINT;
		}
	}

	public static class SupportsReturningIntoCte implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getCteSupport().supports( CteSupport.MutationFeature.RETURNING_INTO_CTE );
		}
	}

	public static class SupportsCombinedMutations implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			final var support = dialect.getCteSupport();
			return support.supports( CteSupport.MutationFeature.RETURNING_INTO_INSERT )
					&& support.supports( CteSupport.MutationFeature.RETURNING_INTO_CTE )
					&& !support.supports( CteSupport.MutationFeature.SINGLE_MUTATION_PER_TABLE );
		}
	}

	public static class SupportsAtomicInsertLogging implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			final var syntax = dialect.getMutationSyntaxSupport();
			return dialect.getCteSupport().supports( CteSupport.MutationFeature.RETURNING_INTO_CTE )
					|| syntax.supports( MutationKind.INSERT, MutationSyntaxCapability.CHANGE_TABLE_IN_INSERT )
					|| syntax.supports( MutationKind.INSERT, MutationSyntaxCapability.OUTPUT_INTO );
		}
	}

	public static class SupportsAtomicPooledInsertLogging implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getCteSupport().supports( CteSupport.MutationFeature.RETURNING_INTO_CTE )
						&& dialect.getSequenceSupport().supportsConditionalNextValueInCte()
					|| dialect.getSequenceSupport().supportsNextValueInWindowFunction()
						&& dialect.getMutationSyntaxSupport()
								.supports( MutationKind.INSERT, MutationSyntaxCapability.CHANGE_TABLE_IN_INSERT );
		}
	}

	public static class SupportsAtomicUpdateLogging implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getCteSupport().supports( CteSupport.MutationFeature.RETURNING_INTO_INSERT )
					|| dialect.getMutationSyntaxSupport()
							.supports( MutationKind.UPDATE, MutationSyntaxCapability.CHANGE_TABLE_IN_INSERT )
					|| dialect.getMutationSyntaxSupport()
							.supports( MutationKind.UPDATE, MutationSyntaxCapability.OUTPUT_INTO );
		}
	}

	public static class SupportsRecursiveCtes implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getCteSupport().supports( CteSupport.RecursiveFeature.RECURSIVE );
		}
	}

	public static class SupportsTruncateTable implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect instanceof MySQLDialect
				|| dialect instanceof H2Dialect
				|| dialect instanceof SQLServerDialect
				|| dialect instanceof PostgreSQLDialect
				|| dialect instanceof GaussDBDialect
				|| dialect instanceof DB2Dialect
				|| dialect instanceof OracleDialect
				|| dialect instanceof SybaseDialect
				|| dialect instanceof DerbyDialect
				|| dialect instanceof HSQLDialect
				|| dialect instanceof CUBRIDDialect;
		}
	}

	public static class SupportsStructAggregate implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// GaussDB M mode (MySQL-compatible) does not support PG-style composite types
			// (CREATE TYPE ... AS (...) is a syntax error), so @Struct aggregate tests are skipped.
			// A mode (openGauss PG kernel) supports them.
			if ( dialect instanceof GaussDBDialect g && g.isMMode() ) {
				return false;
			}
			return supportsAggregate( dialect, SqlTypes.STRUCT );
		}
	}

	public static class SupportsJsonAggregate implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// GaussDB M mode (MySQL-compatible) JSON aggregate read/write expressions are not yet
			// adapted. The read side uses PostgreSQL `->'col'`/`->>'col'`, but M mode needs the
			// `$.col` path form (else "Invalid JSON path expression"). The write side serializes
			// date/timestamp/timestamptz via `to_char`, which M mode rejects: `to_char(timestamp,...)`
			// does not exist, `to_char(date,...)` returns wrong values, and `at time zone 'UTC'`
			// is unavailable. Skip until the M-mode JSON aggregate renderer is rewritten (read path
			// `$.` prefix + write `date_format` + tz handling). A mode (openGauss PG kernel) supports
			// the PostgreSQL JSON function family unchanged.
			if ( dialect instanceof GaussDBDialect g && g.isMMode() ) {
				return false;
			}
			return supportsAggregate( dialect, SqlTypes.JSON );
		}
	}

	public static class SupportsXmlAggregate implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// GaussDB M mode (MySQL-compatible) lacks the PG XML function family
			// (XMLTABLE/xmlexists/xmlquery/xmlagg/xmlelement/xmlparse/extractvalue all fail; only
			// xmltype() exists), so XML aggregate embeddable tests are skipped. A mode supports them.
			if ( dialect instanceof GaussDBDialect g && g.isMMode() ) {
				return false;
			}
			return supportsAggregate( dialect, SqlTypes.SQLXML );
		}
	}

	private static boolean supportsAggregate(Dialect dialect, int aggregateColumnTypeCode) {
		if ( dialect.getAggregateSupport() == null ) {
			return false;
		}
		final TypeConfiguration typeConfiguration = getFunctionContributions( dialect ).getTypeConfiguration();
		try {
			return dialect.getAggregateSupport().aggregateComponentCustomReadExpression(
					new AggregateComponentReadRequest(
							"",
							"",
							"",
							"",
							aggregateColumnTypeCode,
							new SqlTypedMappingImpl(
									null,
									null,
									null,
									null,
									null,
									new BasicTypeImpl<>( StringJavaType.INSTANCE, VarcharJdbcType.INSTANCE )
							),
							typeConfiguration
					)
			) != null;
		}
		catch (UnsupportedOperationException | IllegalArgumentException e) {
			return false;
		}
	}

	public static class SupportsJsonComponentUpdate implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			if ( dialect instanceof GaussDBDialect g && g.isMMode() ) {
				// M mode JSON aggregate write renderer is not yet adapted; see SupportsJsonAggregate.
				return false;
			}
			try {
				dialect.getAggregateSupport().requiresAggregateCustomWriteExpressionRenderer( SqlTypes.JSON );
				return true;
			}
			catch (UnsupportedOperationException | IllegalArgumentException e) {
				return false;
			}
		}
	}

	public static class SupportsXmlComponentUpdate implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			if ( dialect instanceof GaussDBDialect g && g.isMMode() ) {
				// M mode lacks the PG XML function family; see SupportsXmlAggregate.
				return false;
			}
			try {
				dialect.getAggregateSupport().requiresAggregateCustomWriteExpressionRenderer( SqlTypes.SQLXML );
				return true;
			}
			catch (UnsupportedOperationException | IllegalArgumentException e) {
				return false;
			}
		}
	}

	public static class SupportsJsonValue implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_value" );
		}
	}

	public static class SupportsJsonQuery implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_query" );
		}
	}

	public static class SupportsJsonQueryNestedPath implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_query" )
				&& !( dialect instanceof SQLServerDialect )
				&& !( dialect instanceof H2Dialect )
				&& !( dialect instanceof CockroachDialect )
				&& !( dialect instanceof SpannerDialect );
		}
	}

	public static class SupportsJsonExists implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_exists" );
		}
	}

	public static class SupportsJsonArray implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_array" );
		}
	}

	public static class SupportsJsonArrayGet implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction(dialect, "array_get");
		}
	}

	public static class SupportsJsonObject implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_object" );
		}
	}

	public static class SupportsJsonFunctionErrorBehavior implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_value" )
				// H2 emulation doesn't support error behavior
				&& !( dialect instanceof H2Dialect )
				// MariaDB reports the error 4038 as warning and simply returns null
				&& !( dialect instanceof MariaDBDialect )
				// Cockroach doesn't have a native json_value function
				&& !( dialect instanceof CockroachDialect )
				// Spanner does not support ON ERROR or ON EMPTY clauses
				&& !( dialect instanceof SpannerDialect )
				// CUBRID doesn't have a native json_value or json_query function
				&& !( dialect instanceof CUBRIDDialect )
				// PostgreSQL added support for native json_value in version 17
				&& !( dialect instanceof PostgreSQLDialect && dialect.getVersion().isBefore( 17 ) );
		}
	}

	public static class SupportsJsonArrayAgg implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_arrayagg" );
		}
	}

	public static class SupportsJsonArrayAggOrderBy implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_arrayagg" )
				// CUBRID's group_concat can only be ordered by its own argument
				&& !( dialect instanceof CUBRIDDialect );
		}
	}

	public static class SupportsNestedCollectionFetch implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.supportsNestedCollectionFetch();
		}
	}

	public static class SupportsJsonObjectAgg implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_objectagg" )
				// Bug in HSQL: https://sourceforge.net/p/hsqldb/bugs/1718/
				&& !( dialect instanceof HSQLDialect );
		}
	}

	public static class SupportsJsonSet implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_set" );
		}
	}

	public static class SupportsJsonRemove implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_remove" );
		}
	}

	public static class SupportsJsonReplace implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_replace" );
		}
	}

	public static class SupportsJsonInsert implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_insert" );
		}
	}

	public static class SupportsJsonMergepatch implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_mergepatch" );
		}
	}

	public static class SupportsJsonArrayAppend implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_array_append" );
		}
	}

	public static class SupportsJsonArrayInsert implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "json_array_insert" );
		}
	}

	public static class SupportsLenientJsonModification implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			// CUBRID raises an error when the path of json_remove, json_array_append or json_array_insert
			// does not exist, and json_array_insert wraps a target that is not an array
			return !( dialect instanceof CUBRIDDialect );
		}
	}

	public static class SupportsXmlelement implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "xmlelement" );
		}
	}

	public static class SupportsXmlcomment implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "xmlcomment" );
		}
	}

	public static class SupportsXmlforest implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "xmlforest" );
		}
	}

	public static class SupportsXmlconcat implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "xmlconcat" );
		}
	}

	public static class SupportsXmlpi implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "xmlpi" );
		}
	}

	public static class SupportsXmlquery implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "xmlquery" );
		}
	}

	public static class SupportsXmlexists implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "xmlexists" );
		}
	}

	public static class SupportsXmlagg implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "xmlagg" );
		}
	}

	public static class SupportsUnnest implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesSetReturningFunction( dialect, "unnest" ) && !(dialect instanceof TiDBDialect);
		}
	}

	public static class SupportsGenerateSeries implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesSetReturningFunction( dialect, "generate_series" );
		}
	}

	public static class SupportsJsonTable implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesSetReturningFunction( dialect, "json_table" ) && !(dialect instanceof TiDBDialect);
		}
	}

	public static class SupportsXmlTable implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesSetReturningFunction( dialect, "xmltable" );
		}
	}

	public static class SupportsArrayComparison implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return !(dialect instanceof SpannerPostgreSQLDialect || dialect instanceof SpannerDialect);
		}
	}

	public static class SupportsVarSampFunction implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "var_samp" );
		}
	}

	public static class SupportsPrimaryKeyUpdate implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return !(dialect instanceof SpannerPostgreSQLDialect || dialect instanceof SpannerDialect);
		}
	}

	public static class SupportsUserDefinedTypes implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesDdlType( dialect, SqlTypes.STRUCT );
		}
	}

	public static class SupportsArrayAgg implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_agg" );
		}
	}

	public static class SupportsArrayAppend implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_append" );
		}
	}

	public static class SupportsArrayConcat implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_concat" );
		}
	}

	public static class SupportsArrayConstructor implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array" );
		}
	}

	public static class SupportsArrayContains implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_contains" );
		}
	}

	public static class SupportsArrayContainsNullable implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_contains_nullable" );
		}
	}

	public static class SupportsArrayFill implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_fill" );
		}
	}

	public static class SupportsArrayGet implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_get" );
		}
	}

	public static class SupportsArrayIncludes implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_includes" );
		}
	}

	public static class SupportsArrayIntersects implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_intersects" );
		}
	}

	public static class SupportsArrayLength implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_length" );
		}
	}

	public static class SupportsArrayPositions implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_positions" );
		}
	}

	public static class SupportsArrayPosition implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_position" );
		}
	}

	public static class SupportsArrayPrepend implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_prepend" );
		}
	}

	public static class SupportsArrayRemoveIndex implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_remove_index" );
		}
	}

	public static class SupportsArrayRemove implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_remove" );
		}
	}

	public static class SupportsArrayReplace implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_replace" );
		}
	}

	public static class SupportsArraySet implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_set" );
		}
	}

	public static class SupportsArraySlice implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_slice" );
		}
	}

	public static class SupportsArrayToString implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_to_string" );
		}
	}

	public static class SupportsArrayTrim implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_trim" );
		}
	}

	public static class SupportsArrayReverse implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_reverse" );
		}
	}

	public static class SupportsArraySort implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "array_sort" );
		}
	}

	public static class SupportsRegexpLike implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "regexp_like" );
		}
	}

	public static class SupportsIntervalSecondType implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesDdlType( dialect, SqlTypes.INTERVAL_SECOND );
		}
	}

	public static class SupportsVectorType implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesDdlType( dialect, SqlTypes.VECTOR );
		}
	}

	public static class SupportsFloat16VectorType implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesDdlType( dialect, SqlTypes.VECTOR_FLOAT16 );
		}
	}

	public static class SupportsFloatVectorType implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesDdlType( dialect, SqlTypes.VECTOR_FLOAT32 );
		}
	}

	public static class SupportsDoubleVectorType implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesDdlType( dialect, SqlTypes.VECTOR_FLOAT64 );
		}
	}

	public static class SupportsByteVectorType implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesDdlType( dialect, SqlTypes.VECTOR_INT8 );
		}
	}

	public static class SupportsBinaryVectorType implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesDdlType( dialect, SqlTypes.VECTOR_BINARY );
		}
	}

	public static class SupportsSparseFloatVectorType implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesDdlType( dialect, SqlTypes.SPARSE_VECTOR_FLOAT32 );
		}
	}

	public static class SupportsSparseDoubleVectorType implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesDdlType( dialect, SqlTypes.SPARSE_VECTOR_FLOAT64 );
		}
	}

	public static class SupportsSparseByteVectorType implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesDdlType( dialect, SqlTypes.SPARSE_VECTOR_INT8 );
		}
	}

	public static class SupportsCosineDistance implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "cosine_distance" );
		}
	}

	public static class SupportsEuclideanDistance implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "euclidean_distance" );
		}
	}

	public static class SupportsEuclideanSquaredDistance implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "euclidean_squared_distance" );
		}
	}

	public static class SupportsTaxicabDistance implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "taxicab_distance" );
		}
	}

	public static class SupportsHammingDistance implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "hamming_distance" );
		}
	}

	public static class SupportsJaccardDistance implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "jaccard_distance" );
		}
	}

	public static class SupportsInnerProduct implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "inner_product" );
		}
	}

	public static class SupportsVectorDims implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "vector_dims" );
		}
	}

	public static class SupportsVectorNorm implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "vector_norm" );
		}
	}

	public static class SupportsL2Norm implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "l2_norm" );
		}
	}

	public static class SupportsL2Normalize implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "l2_normalize" );
		}
	}

	public static class SupportsSubvector implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "subvector" );
		}
	}

	public static class SupportsBinaryQuantize implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return definesFunction( dialect, "binary_quantize" );
		}
	}

	public static class IsJtds implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect instanceof SybaseDialect && ( (SybaseDialect) dialect ).getDriverKind() == SybaseDriverKind.JTDS;
		}
	}

	public static class IsPgJdbc implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect instanceof PostgreSQLDialect && ( (PostgreSQLDialect) dialect ).getDriverKind() == PostgreSQLDriverKind.PG_JDBC;
		}
	}

	public static class SupportsCommentOn implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getSchemaCommentSupport().placement( org.hibernate.dialect.schema.spi.CommentTarget.TABLE ) != org.hibernate.dialect.schema.spi.CommentPlacement.NONE;
		}
	}

	public static class SupportsStandardArrays implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getArraySupport().supports( ArraySupport.Capability.STANDARD_ARRAY );
		}
	}

	public static class SupportsStructuralArrays implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getPreferredSqlTypeCodeForArray() != SqlTypes.VARBINARY;
		}
	}

	public static class SupportsTypedArrays implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect.getPreferredSqlTypeCodeForArray() == SqlTypes.ARRAY;
		}
	}

	public static class SupportsUpsertOrMerge implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return !(dialect instanceof DerbyDialect);
		}
	}

	public static class SupportsCaseInsensitiveLike implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getPredicateSupport().getCaseInsensitiveLikeOperator().isPresent();
		}
	}

	public static class SupportsNClob implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getNationalizationSupport() == NationalizationSupport.EXPLICIT;
		}
	}

	public static class SupportsUnicodeNClob implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return !(dialect instanceof SybaseASEDialect aseDialect)
					// The jconn driver apparently doesn't support unicode characters
					|| aseDialect.getDriverKind() == SybaseDriverKind.JTDS;
		}
	}

	public static class SupportsTimestampComparison implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return !(dialect instanceof SpannerPostgreSQLDialect);
		}
	}

	public static class SupportsTimestampWithDateComparison implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return !( dialect instanceof SpannerDialect || dialect instanceof SpannerPostgreSQLDialect );
		}
	}

	public static class OracleExtendedStringSize implements DialectFeatureCheck {
		public boolean apply(Dialect dialect) {
			return dialect instanceof OracleDialect oracleDialect
				&& oracleDialect.isExtended();
		}
	}

	private static final HashMap<Dialect, FakeFunctionContributions> FUNCTION_CONTRIBUTIONS = new HashMap<>();

	public static boolean definesFunction(Dialect dialect, String functionName) {
		return getSqmFunctionRegistry( dialect ).findFunctionDescriptor( functionName ) != null;
	}

	public static boolean definesSetReturningFunction(Dialect dialect, String functionName) {
		return getSqmFunctionRegistry( dialect ).findSetReturningFunctionDescriptor( functionName ) != null;
	}

	public static boolean definesDdlType(Dialect dialect, int typeCode) {
		final DdlTypeRegistry ddlTypeRegistry = getFunctionContributions( dialect ).typeConfiguration.getDdlTypeRegistry();
		return ddlTypeRegistry.getDescriptor( typeCode ) != null;
	}

	public static class SupportsSubqueryInSelect implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getSubquerySupport().supports( SubquerySupport.Feature.SELECT_LIST );
		}
	}

	public static class SupportSubqueryAsLeftHandSideInPredicate implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getSubquerySupport().supports( SubquerySupport.Feature.IN_PREDICATE_LHS );
		}
	}

	public static class SupportsNonStandardNativeParameterRendering implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return !ParameterMarkerStrategyStandard.isStandardRenderer( dialect.getNativeParameterMarkerStrategy() );
		}
	}

	public static class SupportsDmlTargetColumnQualifier implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getDmlTargetColumnQualifierSupport() != DmlTargetColumnQualifierSupport.NONE;
		}
	}

	private static SqmFunctionRegistry getSqmFunctionRegistry(Dialect dialect) {
		return getFunctionContributions( dialect ).functionRegistry;
	}

	private static FakeFunctionContributions getFunctionContributions(Dialect dialect) {
		FakeFunctionContributions functionContributions = FUNCTION_CONTRIBUTIONS.get( dialect );
		if ( functionContributions == null ) {
			final TypeConfiguration typeConfiguration = new TypeConfiguration();
			final SqmFunctionRegistry functionRegistry = new SqmFunctionRegistry();
			typeConfiguration.scope( new FakeMetadataBuildingContext( typeConfiguration, functionRegistry ) );
			final FakeTypeContributions typeContributions = new FakeTypeContributions( typeConfiguration );
			functionContributions = new FakeFunctionContributions(
					dialect,
					typeConfiguration,
					functionRegistry
			);
			dialect.contributeTypes( typeContributions, typeConfiguration.getServiceRegistry() );
			dialect.initializeFunctionRegistry( functionContributions );
			for ( TypeContributor typeContributor : ServiceLoader.load( TypeContributor.class ) ) {
				typeContributor.contribute( typeContributions, typeConfiguration.getServiceRegistry() );
			}
			for ( FunctionContributor functionContributor : ServiceLoader.load( FunctionContributor.class ) ) {
				functionContributor.contributeFunctions( functionContributions );
			}
			FUNCTION_CONTRIBUTIONS.put( dialect, functionContributions );
		}
		return functionContributions;
	}

	public static class FakeTypeContributions implements TypeContributions {
		private final TypeConfiguration typeConfiguration;

		@Override
		public void contributeAttributeConverter(Class<? extends AttributeConverter<?, ?>> converterClass) {
		}

		public FakeTypeContributions(TypeConfiguration typeConfiguration) {
			this.typeConfiguration = typeConfiguration;
		}

		@Override
		public TypeConfiguration getTypeConfiguration() {
			return typeConfiguration;
		}
	}

	public static class FakeFunctionContributions implements FunctionContributions {
		private final Dialect dialect;
		private final TypeConfiguration typeConfiguration;
		private final SqmFunctionRegistry functionRegistry;

		public FakeFunctionContributions(Dialect dialect, TypeConfiguration typeConfiguration, SqmFunctionRegistry functionRegistry) {
			this.dialect = dialect;
			this.typeConfiguration = typeConfiguration;
			this.functionRegistry = functionRegistry;
		}

		@Override
		public Dialect getDialect() {
			return dialect;
		}

		@Override
		public TypeConfiguration getTypeConfiguration() {
			return typeConfiguration;
		}

		@Override
		public SqmFunctionRegistry getFunctionRegistry() {
			return functionRegistry;
		}

		@Override
		public ServiceRegistry getServiceRegistry() {
			return null;
		}
	}

	public static class FakeMetadataBuildingContext implements MetadataBuildingContext, InFlightMetadataCollector {

		private final TypeConfiguration typeConfiguration;
		private final SqmFunctionRegistry functionRegistry;
		private final MetadataBuilderImpl.MetadataBuildingOptionsImpl options;
		private final BootstrapContextImpl bootstrapContext;
		private final Database database;

		public FakeMetadataBuildingContext(TypeConfiguration typeConfiguration, SqmFunctionRegistry functionRegistry) {
			this.typeConfiguration = typeConfiguration;
			this.functionRegistry = functionRegistry;
			this.bootstrapContext = new BootstrapContextImpl();
			this.options = new MetadataBuilderImpl.MetadataBuildingOptionsImpl( bootstrapContext.getServiceRegistry() );
			this.options.setBootstrapContext( bootstrapContext );
			this.database = new Database( options, null );
		}

		@Override
		public BootstrapContext getBootstrapContext() {
			return bootstrapContext;
		}

		@Override
		public MetadataBuildingOptions getBuildingOptions() {
			return options;
		}

		@Override
		@Nonnull
		public Database getDatabase() {
			return database;
		}

		@Override
		public MetadataBuildingOptions getMetadataBuildingOptions() {
			return options;
		}

		@Override
		public TypeConfiguration getTypeConfiguration() {
			return typeConfiguration;
		}

		@Override
		public SqmFunctionRegistry getFunctionRegistry() {
			return functionRegistry;
		}

		// The rest are no-ops

		@Override
		public EffectiveMappingDefaults getEffectiveDefaults() {
			return null;
		}

		@Override
		public InFlightMetadataCollector getMetadataCollector() {
			return this;
		}

		@Override
		public ObjectNameNormalizer getObjectNameNormalizer() {
			return null;
		}

		@Override
		public TypeDefinitionRegistry getTypeDefinitionRegistry() {
			return null;
		}

		@Override
		public String getCurrentContributorName() {
			return "";
		}

		@Override
		public GlobalRegistrations getGlobalRegistrations() {
			return null;
		}

		@Override
		public PersistenceUnitMetadata getPersistenceUnitMetadata() {
			return null;
		}

		@Override
		public void addEntityBinding(PersistentClass persistentClass) throws DuplicateMappingException {

		}

		@Override
		public Map<String, PersistentClass> getEntityBindingMap() {
			return Map.of();
		}

		@Override
		public void registerComponent(Component component) {

		}

		@Override
		public void registerGenericComponent(Component component) {

		}

		@Override
		public void registerEmbeddableSubclass(ClassDetails superclass, ClassDetails subclass) {

		}

		@Override
		public List<ClassDetails> getEmbeddableSubclasses(ClassDetails superclass) {
			return List.of();
		}

		@Override
		public void addImport(String importName, String className) throws DuplicateMappingException {

		}

		@Override
		public void addCollectionBinding(Collection collection) throws DuplicateMappingException {

		}

		@Override
		public Table addTable(
				String schema,
				String catalog,
				String name,
				String subselect,
				boolean isAbstract,
				MetadataBuildingContext buildingContext,
				boolean isExplicit) {
			return null;
		}

		@Override
		public Table addDenormalizedTable(
				String schema,
				String catalog,
				String name,
				boolean isAbstract,
				String subselect,
				Table includedTable,
				MetadataBuildingContext buildingContext) throws DuplicateMappingException {
			return null;
		}

		@Override
		public void addNamedQuery(NamedHqlQueryDefinition<?> query) throws DuplicateMappingException {

		}

		@Override
		public void addNamedNativeQuery(NamedNativeQueryDefinition<?> query) throws DuplicateMappingException {

		}

		@Override
		public void addResultSetMapping(NamedResultSetMappingDescriptor resultSetMappingDefinition)
				throws DuplicateMappingException {

		}

		@Override
		public void addNamedProcedureCallDefinition(NamedProcedureCallDefinition definition)
				throws DuplicateMappingException {

		}

		@Override
		public void addNamedEntityGraph(NamedEntityGraphDefinition namedEntityGraphDefinition) {

		}

		@Override
		public void addTypeDefinition(TypeDefinition typeDefinition) {

		}

		@Override
		public void addFilterDefinition(FilterDefinition definition) {

		}

		@Override
		public void addAuxiliaryDatabaseObject(AuxiliaryDatabaseObject auxiliaryDatabaseObject) {

		}

		@Override
		public void addFetchProfile(FetchProfile profile) {

		}

		@Override
		public void addIdentifierGenerator(IdentifierGeneratorDefinition generatorDefinition) {

		}

		@Override
		public ConverterRegistry getConverterRegistry() {
			return null;
		}

		@Override
		public void addAttributeConverter(ConverterDescriptor descriptor) {

		}

		@Override
		public void addAttributeConverter(Class<? extends AttributeConverter<?, ?>> converterClass) {

		}

		@Override
		public void addRegisteredConversion(RegisteredConversion conversion) {

		}

		@Override
		public ConverterAutoApplyHandler getAttributeConverterAutoApplyHandler() {
			return null;
		}

		@Override
		public void addSecondPass(SecondPass secondPass) {

		}

		@Override
		public void addSecondPass(SecondPass sp, boolean onTopOfTheQueue) {

		}

		@Override
		public void addTableNameBinding(Identifier logicalName, Table table) {

		}

		@Override
		public void addTableNameBinding(
				String schema,
				String catalog,
				String logicalName,
				String realTableName,
				Table denormalizedSuperTable) {

		}

		@Override
		public String getLogicalTableName(Table ownerTable) {
			return "";
		}

		@Override
		public String getPhysicalTableName(Identifier logicalName) {
			return "";
		}

		@Override
		public String getPhysicalTableName(String logicalName) {
			return "";
		}

		@Override
		public void addColumnNameBinding(Table table, Identifier logicalColumnName, Column column) {

		}

		@Override
		public void addColumnNameBinding(Table table, String logicalColumnName, Column column) {

		}

		@Override
		public String getPhysicalColumnName(Table table, Identifier logicalName) throws MappingException {
			return "";
		}

		@Override
		public String getPhysicalColumnName(Table table, String logicalName) throws MappingException {
			return "";
		}

		@Override
		public String getLogicalColumnName(Table table, Identifier physicalName) {
			return "";
		}

		@Override
		public String getLogicalColumnName(Table table, String physicalName) {
			return "";
		}

		@Override
		public void addDefaultIdentifierGenerator(IdentifierGeneratorDefinition generatorDefinition) {

		}

		@Override
		public void addDefaultQuery(NamedHqlQueryDefinition<?> queryDefinition) {

		}

		@Override
		public void addDefaultNamedNativeQuery(NamedNativeQueryDefinition<?> query) {

		}

		@Override
		public void addDefaultResultSetMapping(NamedResultSetMappingDescriptor definition) {

		}

		@Override
		public void addDefaultNamedProcedureCall(NamedProcedureCallDefinitionImpl procedureCallDefinition) {

		}

		@Override
		public AnnotatedClassType addClassType(ClassDetails classDetails) {
			return null;
		}

		@Override
		public AnnotatedClassType getClassType(ClassDetails classDetails) {
			return null;
		}

		@Override
		public void addMappedSuperclass(Class<?> type, MappedSuperclass mappedSuperclass) {

		}

		@Override
		public MappedSuperclass getMappedSuperclass(Class<?> type) {
			return null;
		}

		@Override
		public PropertyData getPropertyAnnotatedWithMapsId(ClassDetails persistentClassDetails, String propertyName) {
			return null;
		}

		@Override
		public void addPropertyAnnotatedWithMapsId(
				ClassDetails entityClassDetails,
				PropertyData propertyAnnotatedElement) {

		}

		@Override
		public void addToOneAndIdProperty(ClassDetails entityClassDetails, PropertyData propertyAnnotatedElement) {

		}

		@Override
		public PropertyData getPropertyAnnotatedWithIdAndToOne(
				ClassDetails persistentClassDetails,
				String propertyName) {
			return null;
		}

		@Override
		public boolean isInSecondPass() {
			return false;
		}

		@Override
		public NaturalIdUniqueKeyBinder locateNaturalIdUniqueKeyBinder(String entityName) {
			return null;
		}

		@Override
		public void registerNaturalIdUniqueKeyBinder(String entityName, NaturalIdUniqueKeyBinder ukBinder) {

		}

		@Override
		public void registerValueMappingResolver(Function<MetadataBuildingContext, Boolean> resolver) {

		}

		@Override
		public void registerSerializedValue(BasicValue value) {

		}

		@Override
		public void addJavaTypeRegistration(Class<?> javaType, JavaType<?> jtd) {

		}

		@Override
		public void addJdbcTypeRegistration(int typeCode, JdbcType jdbcType) {

		}

		@Override
		public void registerEmbeddableInstantiator(
				Class<?> embeddableType,
				Class<? extends EmbeddableInstantiator> instantiator) {

		}

		@Override
		public Class<? extends EmbeddableInstantiator> findRegisteredEmbeddableInstantiator(Class<?> embeddableType) {
			return null;
		}

		@Override
		public void registerCompositeUserType(Class<?> embeddableType, Class<? extends CompositeUserType<?>> userType) {

		}

		@Override
		public Class<? extends CompositeUserType<?>> findRegisteredCompositeUserType(Class<?> embeddableType) {
			return null;
		}

		@Override
		public void registerUserType(Class<?> embeddableType, Class<? extends UserType<?>> userType) {

		}

		@Override
		public Class<? extends UserType<?>> findRegisteredUserType(Class<?> basicType) {
			return null;
		}

		@Override
		public void addCollectionTypeRegistration(
				CollectionClassification classification,
				CollectionTypeRegistrationDescriptor descriptor) {

		}

		@Override
		public CollectionTypeRegistrationDescriptor findCollectionTypeRegistration(CollectionClassification classification) {
			return null;
		}

		@Override
		public void addDelayedPropertyReferenceHandler(DelayedPropertyReferenceHandler handler) {

		}

		@Override
		public void addPropertyReference(String entityName, String propertyName) {

		}

		@Override
		public void addUniquePropertyReference(String entityName, String propertyName) {

		}

		@Override
		public void addPropertyReferencedAssociation(String entityName, String propertyName, String syntheticPropertyName) {

		}

		@Override
		public String getPropertyReferencedAssociation(String entityName, String mappedBy) {
			return "";
		}

		@Override
		public void addMappedBy(String name, String mappedBy, String propertyName) {

		}

		@Override
		public String getFromMappedBy(String ownerEntityName, String propertyName) {
			return "";
		}

		@Override
		public EntityTableXref getEntityTableXref(String entityName) {
			return null;
		}

		@Override
		public EntityTableXref addEntityTableXref(
				String entityName,
				Identifier primaryTableLogicalName,
				Table primaryTable,
				EntityTableXref superEntityTableXref) {
			return null;
		}

		@Override
		public Map<String, Join> getJoins(String entityName) {
			return Map.of();
		}

		@Override
		@Nonnull
		public SessionFactoryBuilder getSessionFactoryBuilder() {
			throw new UnsupportedOperationException();
		}

		@Override
		@Nonnull
		public SessionFactoryImplementor buildSessionFactory() {
			throw new UnsupportedOperationException();
		}

		@Override
		@Nullable
		public UUID getUUID() {
			return null;
		}

		@Override
		@Nonnull
		public java.util.Collection<PersistentClass> getEntityBindings() {
			return List.of();
		}

		@Override
		@Nullable
		public PersistentClass getEntityBinding(@Nonnull String entityName) {
			return null;
		}

		@Override
		@Nonnull
		public java.util.Collection<Collection> getCollectionBindings() {
			return List.of();
		}

		@Override
		@Nullable
		public Collection getCollectionBinding(@Nonnull String role) {
			return null;
		}

		@Override
		@Nonnull
		public Map<String, String> getImports() {
			return Map.of();
		}

		@Override
		@Nullable
		public NamedHqlQueryDefinition<?> getNamedHqlQueryMapping(@Nonnull String name) {
			return null;
		}

		@Override
		public void visitNamedHqlQueryDefinitions(@Nonnull Consumer<NamedHqlQueryDefinition<?>> definitionConsumer) {

		}

		@Override
		@Nullable
		public NamedNativeQueryDefinition<?> getNamedNativeQueryMapping(@Nonnull String name) {
			return null;
		}

		@Override
		public void visitNamedNativeQueryDefinitions(
				@Nonnull Consumer<NamedNativeQueryDefinition<?>> definitionConsumer) {

		}

		@Override
		@Nullable
		public NamedProcedureCallDefinition getNamedProcedureCallMapping(@Nonnull String name) {
			return null;
		}

		@Override
		public void visitNamedProcedureCallDefinition(
				@Nonnull Consumer<NamedProcedureCallDefinition> definitionConsumer) {

		}

		@Override
		@Nullable
		public NamedResultSetMappingDescriptor getResultSetMapping(@Nonnull String name) {
			return null;
		}

		@Override
		public void visitNamedResultSetMappingDefinition(
				@Nonnull Consumer<NamedResultSetMappingDescriptor> definitionConsumer) {

		}

		@Override
		@Nullable
		public TypeDefinition getTypeDefinition(@Nonnull String typeName) {
			return null;
		}

		@Override
		@Nonnull
		public Map<String, FilterDefinition> getFilterDefinitions() {
			return Map.of();
		}

		@Override
		@Nullable
		public FilterDefinition getFilterDefinition(@Nonnull String name) {
			return null;
		}

		@Override
		@Nullable
		public FetchProfile getFetchProfile(@Nonnull String name) {
			return null;
		}

		@Override
		@Nonnull
		public java.util.Collection<FetchProfile> getFetchProfiles() {
			return List.of();
		}

		@Override
		@Nullable
		public NamedEntityGraphDefinition getNamedEntityGraph(@Nonnull String name) {
			return null;
		}

		@Override
		@Nonnull
		public Map<String, NamedEntityGraphDefinition> getNamedEntityGraphs() {
			return Map.of();
		}

		@Override
		@Nullable
		public IdentifierGeneratorDefinition getIdentifierGenerator(@Nonnull String name) {
			return null;
		}

		@Override
		@Nonnull
		public java.util.Collection<Table> collectTableMappings() {
			return List.of();
		}

		@Override
		@Nonnull
		public Map<String, SqmFunctionDescriptor> getSqlFunctionMap() {
			return Map.of();
		}

		@Override
		@Nonnull
		public Set<String> getContributors() {
			return Set.of();
		}

		@Override
		public NamedObjectRepository buildNamedQueryRepository() {
			return null;
		}

		@Override
		public List<PersistenceUnitCallbackDefinition> getPersistenceUnitLifecycleCallbackDefinitions() {
			return List.of();
		}

		@Override
		public void orderColumns(boolean forceOrdering) {

		}

		@Override
		public void validate() throws MappingException {

		}

		@Override
		public Set<MappedSuperclass> getMappedSuperclassMappingsCopy() {
			return Set.of();
		}

		@Override
		public void initSessionFactory(SessionFactoryImplementor sessionFactoryImplementor) {

		}

		@Override
		public void visitRegisteredComponents(Consumer<Component> consumer) {

		}

		@Override
		public Component getGenericComponent(Class<?> componentClass) {
			return null;
		}

		@Override
		public DiscriminatorType<?> resolveEmbeddableDiscriminatorType(
				Class<?> embeddableClass,
				Supplier<DiscriminatorType<?>> supplier) {
			return null;
		}

		@Override
		public Type getIdentifierType(String className) throws MappingException {
			return null;
		}

		@Override
		public String getIdentifierPropertyName(String className) throws MappingException {
			return "";
		}

		@Override
		public Type getReferencedPropertyType(String className, String propertyName) throws MappingException {
			return null;
		}
	}
}
