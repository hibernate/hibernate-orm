package org.hibernate.action.queue.spi.bind;

import org.hibernate.HibernateException;
import org.hibernate.Incubating;
import org.hibernate.action.queue.spi.meta.TableDescriptor;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.engine.jdbc.mutation.spi.Binding;
import org.hibernate.engine.jdbc.mutation.spi.BindingGroup;
import org.hibernate.engine.jdbc.mutation.spi.JdbcValueDescriptorAccess;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.sql.spi.mutation.jdbc.PreparableMutationOperation;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Locale;

/// Used to track JDBC value bindings (generally parameters) used in mutation operations.
///
/// @author Steve Ebersole
/// @since 8.0
@Incubating(since = "8.0", group = "action-queue")
public class JdbcValueBindings {
	private final TableDescriptor tableDescriptor;
	private final JdbcValueDescriptorAccess jdbcValueDescriptorAccess;
	private final MutationBindTemplate bindTemplate;
	private final Object[] valuesBySlot;
	private final boolean[] boundSlots;
	private BindingGroup bindingGroup;

	public JdbcValueBindings(TableDescriptor tableDescriptor, JdbcValueDescriptorAccess jdbcValueDescriptorAccess) {
		this.tableDescriptor = tableDescriptor;
		this.jdbcValueDescriptorAccess = jdbcValueDescriptorAccess;
		this.bindTemplate = jdbcValueDescriptorAccess instanceof PreparableMutationOperation preparable
				? MutationBindTemplate.forOperation( preparable )
				: null;
		if ( bindTemplate == null ) {
			this.valuesBySlot = null;
			this.boundSlots = null;
			this.bindingGroup = new BindingGroup( tableDescriptor.name() );
		}
		else {
			this.valuesBySlot = new Object[bindTemplate.slots().length];
			this.boundSlots = new boolean[bindTemplate.slots().length];
		}
	}

	@SuppressWarnings("unchecked")
	public void beforeStatement(PreparedStatement statement, SharedSessionContractImplementor session) {
		if ( bindTemplate == null ) {
			bindingGroup.forEachBinding( binding -> bind( binding.getValueBinder(), binding.getValue(),
					binding.getPosition(), binding.getValueDescriptor().getParameterContext(), statement, session ) );
		}
		else {
			for ( var slot : bindTemplate.slots() ) {
				if ( boundSlots[slot.index()] ) {
					bind( slot.jdbcMapping().getJdbcValueBinder(), valuesBySlot[slot.index()],
							slot.jdbcPosition(), slot.valueDescriptor().getParameterContext(), statement, session );
				}
			}
		}
		if ( jdbcValueDescriptorAccess instanceof PreparableMutationOperation operation ) {
			JdbcParameterBinder.bindSessionValues( statement, operation.getParameterBinders(),
					operation.getExpectation().getNumberOfParametersUsed(), session );
		}
	}

	private static void bind(ValueBinder<Object> binder, Object value, int position, ParameterContext context,
			PreparedStatement statement, SharedSessionContractImplementor session) {
		try {
			binder.bind( statement, resolveValue( value ), position, session, context );
		}
		catch (SQLException e) {
			throw session.getJdbcServices().getSqlExceptionHelper().convert( e,
					String.format( Locale.ROOT, "Unable to bind parameter #%s - %s", position, value ) );
		}
	}

	public static Object resolveValue(Object value) {
		return value instanceof DelayedValueAccess handle ? handle.get() : value;
	}

	public void bindValue(Object columnValue, String columnName, ParameterUsage parameterUsage) {
		assert !(columnValue instanceof org.hibernate.engine.internal.FilteredAssociationState.Key)
				: "Hidden association keys must be decomposed by their attribute mapping before JDBC binding";

		if ( bindTemplate != null ) {
			final BindSlot slot = bindTemplate.findSlot( columnName, parameterUsage );
			if ( slot == null ) {
				throw new HibernateException( "Unable to locate JdbcValueDescriptor for column `" + columnName + "`" );
			}
			if ( !boundSlots[slot.index()] ) {
				valuesBySlot[slot.index()] = columnValue;
				boundSlots[slot.index()] = true;
			}
			return;
		}

		final int count = jdbcValueDescriptorAccess.forEachValueDescriptor(
				tableDescriptor.name(), columnName, parameterUsage,
				descriptor -> bindingGroup.bindValue( columnName, columnValue, descriptor ) );
		if ( count == 0 ) {
			throw new HibernateException( "Unable to locate JdbcValueDescriptor for column `" + columnName + "`" );
		}
	}

	public Object getBoundValue(String columnName, ParameterUsage usage) {
		if ( bindTemplate != null ) {
			final BindSlot slot = bindTemplate.findSlot( columnName, usage );
			return slot == null || !boundSlots[slot.index()] ? null : valuesBySlot[slot.index()];
		}
		final Binding binding = bindingGroup.findBinding( columnName, usage );
		return binding == null ? null : binding.getValue();
	}

	public boolean hasBinding(String columnName, ParameterUsage usage) {
		if ( bindTemplate != null ) {
			final BindSlot slot = bindTemplate.findSlot( columnName, usage );
			return slot != null && boundSlots[slot.index()];
		}
		return bindingGroup.findBinding( columnName, usage ) != null;
	}

	public boolean hasValueDescriptor(String columnName, ParameterUsage usage) {
		if ( bindTemplate != null ) {
			return bindTemplate.findSlot( columnName, usage ) != null;
		}
		return jdbcValueDescriptorAccess.resolveValueDescriptor( tableDescriptor.name(), columnName, usage ) != null;
	}

	public BindingGroup getBindingGroup() {
		if ( bindTemplate != null ) {
			final BindingGroup compatibilityGroup = new BindingGroup( tableDescriptor.name() );
			for ( var slot : bindTemplate.slots() ) {
				if ( boundSlots[slot.index()] ) {
					compatibilityGroup.bindValue( slot.columnName(), valuesBySlot[slot.index()], slot.valueDescriptor() );
				}
			}
			return compatibilityGroup;
		}
		return bindingGroup;
	}

	public void replaceValue(String columnName, ParameterUsage parameterUsage, Object newValue) {
		if ( bindTemplate != null ) {
			final BindSlot slot = bindTemplate.findSlot( columnName, parameterUsage );
			if ( slot == null || !boundSlots[slot.index()] ) {
				throw new IllegalArgumentException( String.format( Locale.ROOT,
						"Could not locate binding [%s : %s]",
						parameterUsage.toString(),
						columnName
				) );
			}
			valuesBySlot[slot.index()] = newValue;
			return;
		}
		final Binding binding = bindingGroup.getBinding( columnName, parameterUsage );
		binding.setValue( newValue );
	}

	public void clear() {
		if ( bindTemplate != null ) {
			Arrays.fill( valuesBySlot, null );
			Arrays.fill( boundSlots, false );
		}
		else {
			bindingGroup.clear();
		}
	}

	/// Form of [#bindValue(Object, String, ParameterUsage)] which is intended for use
	/// as a [org.hibernate.metamodel.mapping.ModelPart.JdbcValueConsumer] with [ParameterUsage#SET] semantics.
	///
	/// @see org.hibernate.metamodel.mapping.ModelPart.JdbcValueConsumer#consume(int, Object, SelectableMapping)
	public void bindAssignment(@SuppressWarnings("unused") int valueIndex, Object value, SelectableMapping jdbcValueMapping) {
		if ( jdbcValueMapping.isFormula() ) {
			// derived values should NEVER be part of the assignment
			return;
		}
		bindValue( value, jdbcValueMapping.getSelectionExpression(), ParameterUsage.SET );
	}

	/// Form of [#bindAssignment(int, Object, SelectableMapping)] which performs the binding
	/// only if the passed `jdbcValueMapping` is [insertable][SelectableMapping#isInsertable()].
	///
	/// @apiNote We define this as a separate method to avoid lambda creation.
	public void bindInsertAssignment(@SuppressWarnings("unused") int valueIndex, Object value, SelectableMapping jdbcValueMapping) {
		if ( !jdbcValueMapping.isFormula() && jdbcValueMapping.isInsertable() ) {
			bindValue( value, jdbcValueMapping.getSelectionExpression(), ParameterUsage.SET );
		}
	}

	/// Form of [#bindAssignment(int, Object, SelectableMapping)] which performs the binding
	/// only if the passed `jdbcValueMapping` is [updateable][SelectableMapping#isUpdateable()].
	///
	/// @apiNote We define this as a separate method to avoid lambda creation.
	public void bindUpdateAssignment(@SuppressWarnings("unused") int valueIndex, Object value, SelectableMapping jdbcValueMapping) {
		if ( !jdbcValueMapping.isFormula() && jdbcValueMapping.isUpdateable() ) {
			bindValue( value, jdbcValueMapping.getSelectionExpression(), ParameterUsage.SET );
		}
	}

	/// Form of [#bindValue(Object, String, ParameterUsage)] which is intended for use
	/// as a [org.hibernate.metamodel.mapping.ModelPart.JdbcValueConsumer] with [ParameterUsage#RESTRICT] semantics.
	///
	///
	/// @see org.hibernate.metamodel.mapping.ModelPart.JdbcValueConsumer#consume(int, Object, SelectableMapping)
	public void bindRestriction(@SuppressWarnings("unused") int valueIndex, Object value, SelectableMapping jdbcValueMapping) {
		if ( jdbcValueMapping.isFormula() ) {
			return;
		}
		bindValue( value, jdbcValueMapping.getSelectionExpression(), ParameterUsage.RESTRICT );
	}

	/// Form of [#bindRestriction(int, Object, SelectableMapping)] which performs the binding
	/// only if the passed `jdbcValueMapping` is [updateable][SelectableMapping#isUpdateable()].
	///
	/// @apiNote We define this as a separate method to avoid lambda creation.
	public void bindUpdateRestriction(@SuppressWarnings("unused") int valueIndex, Object value, SelectableMapping jdbcValueMapping) {
		if ( !jdbcValueMapping.isFormula() && jdbcValueMapping.isUpdateable() ) {
			bindValue( value, jdbcValueMapping.getSelectionExpression(), ParameterUsage.RESTRICT );
		}
	}
}
