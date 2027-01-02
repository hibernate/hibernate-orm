package org.hibernate.action.queue.internal.decompose.entity;

import java.util.function.BiConsumer;

import org.hibernate.action.queue.internal.decompose.collection.DecompositionSupport;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.EventType;
import org.hibernate.generator.Generator;
import org.hibernate.generator.OnExecutionGenerator;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.persister.entity.EntityPersister;

/// @author Steve Ebersole
public class DecompositionHelper {
	static boolean isIncludedInOptimisticLock(AttributeMapping attribute, boolean[] versionability, Object[] loadedState) {
		final int index = attribute.getStateArrayPosition();
		// Versionless locking compares the values that were actually observed.
		return !attribute.isPluralAttributeMapping() && versionability[index]
				&& loadedState[index] != LazyPropertyInitializer.UNFETCHED_PROPERTY;
	}

	static boolean hasSqlGeneratedUpdate(Generator generator, Object entity, SharedSessionContractImplementor session) {
		return generator instanceof OnExecutionGenerator onExecution
				&& generator.generatesOnUpdate()
				&& hasValueGenerationOnExecution( onExecution, EventType.UPDATE, entity, session,
						session.getFactory().getJdbcServices().getDialect() );
	}

	public static boolean hasValueGenerationOnExecution(
			OnExecutionGenerator generator,
			EventType eventType,
			Object entity,
			SharedSessionContractImplementor session,
			Dialect dialect) {
		final boolean generatedOnExecution = session == null
				? generator.generatedOnExecution()
				: generator.generatedOnExecution( entity, session );
		return generatedOnExecution
			&& hasValueGenerationOnExecution( generator, eventType, dialect );
	}

	private static boolean hasValueGenerationOnExecution(
			OnExecutionGenerator generator,
			EventType eventType,
			Dialect dialect) {
		if ( generator.getEventTypes().contains( eventType ) ) {
			final boolean[] columnInclusions = generator.getColumnInclusions( dialect, eventType );
			if ( columnInclusions != null ) {
				for ( boolean included : columnInclusions ) {
					if ( !included ) {
						return true;
					}
				}
			}
			if ( !generator.referenceColumnsInSql( dialect, eventType ) ) {
				return false;
			}
			else if ( !generator.writePropertyValue( eventType ) ) {
				return true;
			}
			else {
				final String[] columnValues = generator.getReferencedColumnValues( dialect, eventType );
				if ( columnValues != null ) {
					for ( int i = 0; i < columnValues.length; i++ ) {
						if ( (columnInclusions == null || columnInclusions[i])
								&& !"?".equals( columnValues[i] ) ) {
							return true;
						}
					}
				}
				return false;
			}
		}
		else {
			return false;
		}
	}

	/// Creates a no-op operation, ordered after the current-table operations of
	/// an entity mutation, whose callback records the mutated entity on behalf
	/// of a table derived from its current rows.
	///
	/// @param identifier the identifier, or `null` if an insert generates it
	/// @param recorder receives the identifier, which is assigned to the entity
	///                 by the time the callback is invoked
	static FlushOperation createChangeRecorder(
			EntityPersister entityPersister,
			int ordinalBase,
			Object identifier,
			Object entity,
			BiConsumer<Object, SessionImplementor> recorder) {
		return DecompositionSupport.createNoOpCallbackCarrier(
				entityPersister.getIdentifierTableDescriptor(),
				ordinalBase * 1_000 + 900,
				session -> recorder.accept( resolveIdentifier( entityPersister, identifier, entity, session ), session )
		);
	}

	/// The identifier of an entity, which an insert may only just have generated.
	static Object resolveIdentifier(
			EntityPersister entityPersister, Object identifier, Object entity, SessionImplementor session) {
		return identifier == null ? entityPersister.getIdentifier( entity, session ) : identifier;
	}
}
