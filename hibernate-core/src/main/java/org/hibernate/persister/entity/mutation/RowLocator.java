package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.MappingException;
import org.hibernate.StaleObjectStateException;
import org.hibernate.action.queue.spi.bind.JdbcValueBindings;
import org.hibernate.engine.internal.TenantIdHelper;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.loader.ast.internal.SingleIdEntityLoaderSupport;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.UnionSubclassEntityPersister;
import org.hibernate.persister.entity.mutation.RowLocation.KeyValue;
import org.hibernate.persister.state.spi.RowRestrictionCollector;
import org.hibernate.sql.Restriction;
import org.hibernate.sql.ast.spi.model.builder.RestrictedTableMutationBuilder;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.sql.spi.mutation.TableMapping;
import org.hibernate.sql.spi.mutation.TableMapping.MutationDetails;

import static java.util.Arrays.fill;
import static java.util.Comparator.comparingInt;
import static org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer.UNFETCHED_PROPERTY;
import static org.hibernate.dialect.sql.ast.spi.StandardSqlAstTranslator.identifierRestriction;

/// Locates the row of an instance of an entity in each table which holds a
/// row of the instance, when the row is updated or deleted.
///
/// The key of a table is not always enough to locate the row of an instance.
/// A statement which updates or deletes the row is further restricted by:
///
/// - _key restrictions_, which compare columns of the row with the values
///   they had when the instance was loaded. These are the columns of a
///   [partition key][org.hibernate.annotations.PartitionKey], and of any
///   attribute a [state management strategy][RowRestrictionCollector#addKeyRestriction]
///   declares to belong to the key of the row.
/// - _null restrictions_, which [require a column to be null][RowRestrictionCollector#addNullRestriction],
///   so distinguishing the current row of an instance from its other rows.
/// - the _tenant restriction_, which compares the
///   [tenant id][org.hibernate.annotations.TenantId] column with the tenant
///   of the session.
///
/// The tables which hold a row of an instance are the tables of the entity,
/// and its _auxiliary tables_, such as a history table or an audit log table,
/// which hold copies of the rows of a table of the entity. The row of an
/// instance in an auxiliary table is located by the key columns which the
/// auxiliary table copies, and by the
/// [null restrictions][RowRestrictionCollector#addAuxiliaryNullRestriction]
/// of the auxiliary table itself. A statement is restricted by whatever
/// restrictions belong to the table it mutates.
///
/// A statement is built with [#applyRestrictions], and its parameters are
/// bound with [#bindRestrictions]. The values of the key columns of a given
/// instance are its [RowLocation], obtained from [#locate].
///
/// @see EntityPersister#getRowLocator()
/// @see org.hibernate.persister.state.spi.StateManagement#contributeRowRestrictions
///
/// @author Gavin King
/// @since 8.0
@Incubating(since = "8.0")
public final class RowLocator {
	private final EntityPersister persister;
	private final List<KeyRestriction> keyRestrictions;
	private final List<NullRestriction> nullRestrictions;
	/// The auxiliary table of each table of the entity which has one.
	private final Map<String, AuxiliaryTable> auxiliaryTables;
	/// The number of key columns of every table, counting the copies held by auxiliary tables.
	private final int keyColumnCount;
	private final RowLocation unknownLocation;
	private final RowLocator upsertLocator;

	/// @param upsert whether this is the locator of an upsert,
	///               which is its own upsert locator
	private RowLocator(
			@Nonnull EntityPersister persister,
			@Nonnull List<KeyRestriction> keyRestrictions,
			@Nonnull List<NullRestriction> nullRestrictions,
			@Nonnull Map<String, AuxiliaryTable> auxiliaryTables,
			boolean upsert) {
		this.persister = persister;
		this.keyRestrictions = keyRestrictions;
		this.nullRestrictions = nullRestrictions;
		this.auxiliaryTables = auxiliaryTables;
		int count = 0;
		for ( var restriction : keyRestrictions ) {
			final var attribute = restriction.attribute();
			for ( int i = 0; i < attribute.getJdbcTypeCount(); i++ ) {
				final var column = attribute.getSelectable( i );
				if ( restriction.restricts( column ) ) {
					final String tableName = persister.physicalTableNameForMutation( column );
					count += auxiliaryTableName( tableName, column ) == null ? 1 : 2;
				}
			}
		}
		keyColumnCount = count;
		unknownLocation = new RowLocation( List.of(), count > 0 );
		upsertLocator = upsert ? this : createUpsertLocator();
	}

	@Nonnull
	private RowLocator createUpsertLocator() {
		final var primaryKeyRestrictions =
				new ArrayList<KeyRestriction>( keyRestrictions.size() );
		for ( var restriction : keyRestrictions ) {
			if ( restriction.primaryKey() ) {
				primaryKeyRestrictions.add( restriction );
			}
		}
		return primaryKeyRestrictions.size() == keyRestrictions.size()
			&& nullRestrictions.isEmpty()
				? this
				: new RowLocator( persister, List.copyOf( primaryKeyRestrictions ), List.of(), auxiliaryTables, true );
	}

	/// Creates the row locator of the given entity, from its partition key,
	/// its tenant id, and the given contributed restrictions.
	///
	/// @param contributor contributes the restrictions of the state management
	///                    strategy of the entity
	@Nonnull
	public static RowLocator create(
			@Nonnull EntityPersister persister,
			@Nonnull Consumer<RowRestrictionCollector> contributor) {
		final var collector = new Collector( persister );
		contributor.accept( collector );
		return collector.build();
	}

	/// The row locator of an upsert, which matches a row by the primary key
	/// of its table, since it does not know whether the row exists. A key
	/// column which does not belong to the primary key is then a column like
	/// any other, which the upsert assigns, and no column is required to be
	/// null, since that is not something a primary key can express.
	@Nonnull
	public RowLocator forUpsert() {
		return upsertLocator;
	}

	/// Whether a row is located by the values of key columns, so that the
	/// state of an instance is needed to locate its row.
	public boolean hasKeyRestrictions() {
		return keyColumnCount > 0;
	}

	/// The location of the row of an instance of which nothing is known. No
	/// key column of the row is then compared.
	@Nonnull
	public RowLocation unknownLocation() {
		return unknownLocation;
	}

	/// The location of the row of an instance with the given state, which is
	/// its state when it was loaded, in every table which holds a row of the
	/// instance. The value of a key column is unknown when there is no such
	/// state, or the attribute was never fetched.
	@Nonnull
	public RowLocation locate(@Nullable Object[] state, @Nonnull SharedSessionContractImplementor session) {
		if ( state == null || keyColumnCount == 0 ) {
			return unknownLocation;
		}
		final var values = new ArrayList<KeyValue>( keyColumnCount );
		for ( var restriction : keyRestrictions ) {
			final var attribute = restriction.attribute();
			final Object attributeValue = state[attribute.getStateArrayPosition()];
			if ( attributeValue != UNFETCHED_PROPERTY ) {
				attribute.decompose(
						attributeValue,
						(index, value, column) -> {
							if ( restriction.restricts( column ) ) {
								final String tableName = persister.physicalTableNameForMutation( column );
								values.add( new KeyValue( tableName, column, value ) );
								final String auxiliaryTableName = auxiliaryTableName( tableName, column );
								if ( auxiliaryTableName != null ) {
									values.add( new KeyValue( auxiliaryTableName, column, value ) );
								}
							}
						},
						session
				);
			}
		}
		boolean dynamic = values.size() < keyColumnCount;
		for ( int i = 0; !dynamic && i < values.size(); i++ ) {
			dynamic = values.get( i ).value() == null;
		}
		return new RowLocation( values, dynamic );
	}

	/// The location of the row of an instance which is deleted. Custom SQL has
	/// a fixed list of parameters, so an unknown value of a key column of a
	/// table with a custom SQL delete is read from the database.
	///
	/// @param customDeleteTables the names of the tables with a custom SQL delete
	@Nonnull
	public RowLocation locateForDelete(
			@Nonnull Object identifier,
			@Nullable Object[] loadedState,
			@Nonnull Set<String> customDeleteTables,
			@Nonnull SharedSessionContractImplementor session) {
		if ( customDeleteTables.isEmpty() ) {
			return locate( loadedState, session );
		}
		final var missingAttributes = new ArrayList<AttributeMapping>();
		for ( var restriction : keyRestrictions ) {
			final var attribute = restriction.attribute();
			if ( loadedState == null || loadedState[attribute.getStateArrayPosition()] == UNFETCHED_PROPERTY ) {
				for ( int j = 0; j < attribute.getJdbcTypeCount(); j++ ) {
					final var column = attribute.getSelectable( j );
					if ( restriction.restricts( column )
							&& customDeleteTables.contains( persister.physicalTableNameForMutation( column ) ) ) {
						missingAttributes.add( attribute );
						break;
					}
				}
			}
		}
		if ( missingAttributes.isEmpty() ) {
			return locate( loadedState, session );
		}

		final var snapshot =
				SingleIdEntityLoaderSupport.loadAttributeSnapshot( persister, identifier, missingAttributes, session );
		if ( snapshot == null ) {
			throw new StaleObjectStateException( persister.getEntityName(), identifier );
		}
		final Object[] keyState;
		if ( loadedState == null ) {
			keyState = new Object[persister.getPropertySpan()];
			fill( keyState, UNFETCHED_PROPERTY );
		}
		else {
			keyState = loadedState.clone();
		}
		for ( int i = 0; i < missingAttributes.size(); i++ ) {
			keyState[missingAttributes.get( i ).getStateArrayPosition()] = snapshot[i];
		}
		return locate( keyState, session );
	}

	/// Restricts statements which update or delete the row of an instance.
	///
	/// @param builders the builder of the statement which mutates the table
	///                 with a given name, if any
	/// @param location the location of the row, or `null` for a statement
	///                 with a parameter for each key column
	/// @param mutationDetails the details of the kind of mutation being built
	public void applyRestrictions(
			@Nonnull Function<String, ? extends RestrictedTableMutationBuilder<?, ?>> builders,
			@Nullable RowLocation location,
			@Nonnull Function<TableMapping, MutationDetails> mutationDetails) {
		applyKeyRestrictions( builders, location, mutationDetails );
		applyFixedRestrictions( builders );
	}

	/// Restricts a statement which updates or deletes the row of an instance
	/// in the table with the given name.
	///
	/// @param location the location of the row, or `null` for a statement
	///                 with a parameter for each key column
	/// @param mutationDetails the details of the kind of mutation being built
	public void applyRestrictions(
			@Nonnull String tableName,
			@Nonnull RestrictedTableMutationBuilder<?, ?> builder,
			@Nullable RowLocation location,
			@Nonnull Function<TableMapping, MutationDetails> mutationDetails) {
		applyRestrictions( name -> tableName.equals( name ) ? builder : null, location, mutationDetails );
	}

	/// Restricts statements which update or delete the row of an instance by
	/// the restrictions which do not depend on its location: its null
	/// restrictions and its tenant restriction. Used by itself when the key
	/// columns of the row are not to be compared.
	public void applyFixedRestrictions(
			@Nonnull Function<String, ? extends RestrictedTableMutationBuilder<?, ?>> builders) {
		for ( int i = 0; i < nullRestrictions.size(); i++ ) {
			final var restriction = nullRestrictions.get( i );
			final var builder = builders.apply( restriction.tableName() );
			if ( builder != null ) {
				builder.addNullRestriction( restriction.column() );
			}
		}
		final var tenantAttribute = TenantIdHelper.tenantIdAttribute( persister );
		if ( tenantAttribute != null ) {
			final var column = tenantAttribute.getSelectable( 0 );
			final var builder = builders.apply( persister.physicalTableNameForMutation( column ) );
			if ( builder != null ) {
				TenantIdHelper.applyTenantRestriction( persister, builder );
			}
		}
	}

	/// Locates the current row by identifier in a simple select or update.
	/// Each restriction compares a key column with a parameter holding
	/// the Java identifier, using the same equality as a query by identifier.
	public void applyIdentifierRestrictions(
			@Nonnull EntityTableMapping table,
			@Nonnull Consumer<Restriction> restriction,
			@Nonnull Consumer<String> nullRestriction
	) {
		for ( var column : table.getKeyMapping().getKeyColumns() ) {
			restriction.accept( identifierRestriction( persister.getFactory(), column ) );
		}
		applyNullRestrictions( table.getTableName(), nullRestriction );
	}

	/// Restricts a statement which reads, locks, or updates the row of an
	/// instance in the table with the given name, given only its identifier,
	/// by the null restrictions of the table, so that it affects the row which
	/// an update or delete of the instance would. No key column is compared,
	/// since the state of the instance is unknown, and the tenant is not
	/// restricted.
	///
	/// @param nullRestriction adds a restriction requiring the column with
	///                        the given name to be null
	public void applyNullRestrictions(@Nonnull String tableName, @Nonnull Consumer<String> nullRestriction) {
		for ( int i = 0; i < nullRestrictions.size(); i++ ) {
			final var restriction = nullRestrictions.get( i );
			if ( restriction.tableName().equals( tableName ) ) {
				nullRestriction.accept( restriction.column().getSelectionExpression() );
			}
		}
	}

	/// Calls the given consumer with each column which the null restrictions
	/// of the table with the given name require to be null.
	public void forEachNullRestriction(@Nonnull String tableName, @Nonnull Consumer<SelectableMapping> column) {
		for ( int i = 0; i < nullRestrictions.size(); i++ ) {
			final var restriction = nullRestrictions.get( i );
			// A union and each of its concrete tables expose the same restricted columns.
			if ( restriction.tableName().equals( tableName )
					|| persister instanceof UnionSubclassEntityPersister
							&& restriction.tableName().equals( persister.getIdentifierTableName() ) ) {
				column.accept( restriction.column() );
			}
		}
	}

	/// Restricts statements which update or delete the row of an instance by
	/// its key restrictions alone.
	///
	/// @param builders the builder of the statement which mutates the table
	///                 with a given name, if any
	/// @param location the location of the row, or `null` for a statement
	///                 with a parameter for each key column
	/// @param mutationDetails the details of the kind of mutation being built
	public void applyKeyRestrictions(
			@Nonnull Function<String, ? extends RestrictedTableMutationBuilder<?, ?>> builders,
			@Nullable RowLocation location,
			@Nonnull Function<TableMapping, MutationDetails> mutationDetails) {
		if ( location == null ) {
			for ( var restriction : keyRestrictions ) {
				restriction.attribute().forEachSelectable( (index, column) -> {
					if ( restriction.restricts( column ) ) {
						final String tableName = persister.physicalTableNameForMutation( column );
						addKeyRestriction( builders.apply( tableName ), column );
						final String auxiliaryTableName = auxiliaryTableName( tableName, column );
						if ( auxiliaryTableName != null ) {
							addKeyRestriction( builders.apply( auxiliaryTableName ), column );
						}
					}
				} );
			}
		}
		else {
			for ( var key : location.keyValues() ) {
				final var builder = builders.apply( key.table() );
				if ( builder != null ) {
					final var details = mutationDetails.apply( builder.getMutatingTable().getTableMapping() );
					if ( key.value() == null && details.getCustomSql() == null ) {
						builder.addNullRestriction( key.column() );
					}
					else {
						builder.addKeyRestrictionLeniently( key.column() );
					}
				}
			}
		}
	}

	private static void addKeyRestriction(
			@Nullable RestrictedTableMutationBuilder<?, ?> builder,
			@Nonnull SelectableMapping column) {
		if ( builder != null ) {
			builder.addKeyRestrictionLeniently( column );
		}
	}

	/// Binds the restrictions of an operation of the graph action queue which
	/// mutates the table with the given name.
	public void bindRestrictions(
			@Nonnull RowLocation location,
			@Nonnull String tableName,
			@Nonnull JdbcValueBindings bindings,
			@Nonnull MutationOperation operation,
			@Nonnull SharedSessionContractImplementor session) {
		for ( var key : location.keyValues() ) {
			if ( key.table().equals( tableName ) && isBound( key, operation ) ) {
				bindings.bindValue( key.value(), key.column().getSelectionExpression(), ParameterUsage.RESTRICT );
			}
		}
		TenantIdHelper.bindTenantRestriction( persister, operation, bindings, session );
	}

	/// Binds the restrictions of the operations executed by a
	/// [org.hibernate.engine.jdbc.mutation.MutationExecutor].
	///
	/// @param operations the operation which mutates the table with a given
	///                   name, if any
	public void bindRestrictions(
			@Nonnull RowLocation location,
			@Nonnull org.hibernate.engine.jdbc.mutation.JdbcValueBindings bindings,
			@Nonnull Function<String, ? extends MutationOperation> operations,
			@Nonnull SharedSessionContractImplementor session) {
		for ( var key : location.keyValues() ) {
			final var operation = operations.apply( key.table() );
			if ( operation != null && isBound( key, operation ) ) {
				bindings.bindValue( key.value(), key.table(), key.column().getSelectionExpression(), ParameterUsage.RESTRICT );
			}
		}
		final var tenantAttribute = TenantIdHelper.tenantIdAttribute( persister );
		if ( tenantAttribute != null ) {
			final var operation =
					operations.apply( persister.physicalTableNameForMutation( tenantAttribute.getSelectable( 0 ) ) );
			if ( operation != null ) {
				bindTenantRestriction( bindings, operation, session );
			}
		}
	}

	/// Binds the restrictions of the single operation executed by a
	/// [org.hibernate.engine.jdbc.mutation.MutationExecutor].
	public void bindRestrictions(
			@Nonnull RowLocation location,
			@Nonnull org.hibernate.engine.jdbc.mutation.JdbcValueBindings bindings,
			@Nonnull MutationOperation operation,
			@Nonnull SharedSessionContractImplementor session) {
		final String tableName = operation.getTableDetails().getTableName();
		for ( var key : location.keyValues() ) {
			if ( key.table().equals( tableName ) && isBound( key, operation ) ) {
				bindings.bindValue( key.value(), tableName, key.column().getSelectionExpression(), ParameterUsage.RESTRICT );
			}
		}
		bindTenantRestriction( bindings, operation, session );
	}

	private void bindTenantRestriction(
			@Nonnull org.hibernate.engine.jdbc.mutation.JdbcValueBindings bindings,
			@Nonnull MutationOperation operation,
			@Nonnull SharedSessionContractImplementor session) {
		// Custom SQL may omit the parameter of the tenant restriction.
		final var column = TenantIdHelper.tenantIdColumn( persister, operation );
		if ( column != null ) {
			bindings.bindValue(
					session.isRootTenant() ? null : session.getTenantIdentifierValue(),
					operation.getTableDetails().getTableName(),
					column.getSelectionExpression(),
					ParameterUsage.TENANT
			);
		}
	}

	/// IS NULL has no parameter. Custom SQL can still have one for a null value.
	private static boolean isBound(@Nonnull KeyValue key, @Nonnull MutationOperation operation) {
		return key.value() != null
			|| operation.findValueDescriptor( key.column().getSelectionExpression(), ParameterUsage.RESTRICT ) != null;
	}

	/// The name of the auxiliary table which copies the given column of the
	/// table with the given name, if there is one.
	@Nullable
	private String auxiliaryTableName(@Nonnull String tableName, @Nonnull SelectableMapping column) {
		final var auxiliaryTable = auxiliaryTables.get( tableName );
		return auxiliaryTable != null && auxiliaryTable.copiedColumns().contains( column.getSelectionExpression() )
				? auxiliaryTable.name()
				: null;
	}

	/// The columns of an attribute which belong to the key of a row.
	///
	/// @param partitionKey whether only the partition key columns of the
	///                     attribute are key columns
	/// @param primaryKey whether the columns belong to the primary key of
	///                   their table
	private record KeyRestriction(@Nonnull AttributeMapping attribute, boolean partitionKey, boolean primaryKey) {
		boolean restricts(@Nonnull SelectableMapping column) {
			return !column.isFormula() && ( !partitionKey || column.isPartitioned() );
		}

		int columnCount() {
			int count = 0;
			for ( int i = 0; i < attribute.getJdbcTypeCount(); i++ ) {
				if ( restricts( attribute.getSelectable( i ) ) ) {
					count++;
				}
			}
			return count;
		}
	}

	/// A column of a table which is null in the row of an instance.
	private record NullRestriction(@Nonnull String tableName, @Nonnull SelectableMapping column) {
	}

	/// A table which holds copies of the rows of a table of the entity.
	///
	/// @param copiedColumns the columns it copies
	private record AuxiliaryTable(@Nonnull String name, @Nonnull Set<String> copiedColumns) {
	}

	private static final class Collector implements RowRestrictionCollector {
		private final EntityPersister persister;
		private final List<KeyRestriction> keyRestrictions = new ArrayList<>();
		private final List<NullRestriction> nullRestrictions = new ArrayList<>();
		private final Map<String, AuxiliaryTable> auxiliaryTables = new HashMap<>();

		Collector(@Nonnull EntityPersister persister) {
			this.persister = persister;
			if ( persister.hasPartitionedSelectionMapping() ) {
				final var attributes = persister.getAttributeMappings();
				for ( int i = 0; i < attributes.size(); i++ ) {
					final var attribute = attributes.get( i );
					final var restriction =
							new KeyRestriction( attribute, true, persister.isPartitionKeyInPrimaryKey( attribute ) );
					if ( restriction.columnCount() > 0 ) {
						keyRestrictions.add( restriction );
					}
				}
			}
		}

		@Override
		public void addKeyRestriction(@Nonnull AttributeMapping attribute) {
			// every column of the attribute is a key column, even if only some belong to the partition key
			keyRestrictions.removeIf( restriction -> restriction.attribute() == attribute );
			keyRestrictions.add( new KeyRestriction( attribute, false, true ) );
		}

		@Override
		public void addNullRestriction(@Nonnull SelectableMapping column) {
			nullRestrictions.add( new NullRestriction( persister.physicalTableNameForMutation( column ), column ) );
		}

		@Override
		public void addAuxiliaryNullRestriction(@Nonnull String tableName, @Nonnull SelectableMapping column) {
			final var auxiliaryMapping = persister.getAuxiliaryMapping();
			if ( auxiliaryMapping == null ) {
				throw new MappingException( "Entity '" + persister.getEntityName() + "' has no auxiliary tables" );
			}
			final var auxiliaryTable = auxiliaryTables.computeIfAbsent( tableName,
					name -> new AuxiliaryTable( auxiliaryMapping.resolveTableName( name ),
							Set.copyOf( auxiliaryMapping.getCopiedColumns( name ) ) ) );
			nullRestrictions.add( new NullRestriction( auxiliaryTable.name(), column ) );
		}

		@Nonnull
		RowLocator build() {
			keyRestrictions.sort( comparingInt( restriction -> restriction.attribute().getStateArrayPosition() ) );
			return new RowLocator(
					persister,
					List.copyOf( keyRestrictions ),
					List.copyOf( nullRestrictions ),
					Map.copyOf( auxiliaryTables ),
					false
			);
		}
	}
}
