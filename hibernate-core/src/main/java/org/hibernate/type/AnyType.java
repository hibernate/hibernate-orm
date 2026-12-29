package org.hibernate.type;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.SPI;

import org.hibernate.Hibernate;
import org.hibernate.HibernateException;
import org.hibernate.MappingException;
import org.hibernate.PropertyNotFoundException;
import org.hibernate.TransientObjectException;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer;
import org.hibernate.engine.FetchStyle;
import org.hibernate.cascade.spi.CascadeStyle;
import org.hibernate.cascade.spi.CascadeStyles;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.Joinable;
import org.hibernate.type.spi.TypeConfiguration;

import java.io.Serializable;
import java.lang.reflect.Method;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;

import static org.hibernate.engine.internal.ForeignKeys.getEntityIdentifierIfNotUnsaved;
import static org.hibernate.internal.util.collections.ArrayHelper.join;
import static org.hibernate.metamodel.internal.FullNameImplicitDiscriminatorStrategy.FULL_NAME_STRATEGY;
import static org.hibernate.pretty.MessageHelper.infoString;

/**
 * Handles "any" mappings
 *
 * @author Gavin King
 */
@SPI
public class AnyType extends AbstractType implements CompositeType, AssociationType {
	private final Type identifierType;
	private final MetaType discriminatorType;
	private final boolean eager;

	@Internal
	public AnyType(TypeConfiguration typeConfiguration, MetaType discriminatorType, Type identifierType, boolean lazy) {
		this.discriminatorType = discriminatorType;
		this.identifierType = identifierType;
		this.eager = !lazy;
	}

	/**
	 * @deprecated Use {@linkplain AnyType#AnyType(TypeConfiguration, MetaType, Type, boolean)} instead
	 */
	@Deprecated
	public AnyType(TypeConfiguration typeConfiguration, Type discriminatorType, Type identifierType, boolean lazy) {
		this(
				typeConfiguration,
				wrapDiscriminatorType( discriminatorType ),
				identifierType,
				lazy
		);
	}

	private static MetaType wrapDiscriminatorType(Type discriminatorType) {
		if ( discriminatorType instanceof MetaType metaType ) {
			return metaType;
		}

		return new MetaType( discriminatorType, FULL_NAME_STRATEGY, null );
	}

	public Type getIdentifierType() {
		return identifierType;
	}

	public Type getDiscriminatorType() {
		return discriminatorType;
	}


	// general Type metadata ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override
	public String getName() {
		return "object";
	}

	@Override
	public Class<?> getReturnedClass() {
		return Object.class;
	}

	@Override
	public int[] getSqlTypeCodes(MappingContext mappingContext) throws MappingException {
		return join( discriminatorType.getSqlTypeCodes( mappingContext ), identifierType.getSqlTypeCodes( mappingContext ) );
	}

	@Override
	public Object[] getPropertyValues(Object component) {
		throw new UnsupportedOperationException();
	}

	@Override
	public boolean isAnyType() {
		return true;
	}

	@Override
	public boolean isAssociationType() {
		return true;
	}

	@Override
	public boolean isComponentType() {
		return true;
	}

	@Override
	public boolean isEmbedded() {
		return false;
	}

	@Override
	public boolean isMutable() {
		return false;
	}

	@Override
	public Object deepCopy(Object value, SessionFactoryImplementor factory) {
		return value;
	}


	// general Type functionality ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override
	public int compare(Object x, Object y) {
		throw new UnsupportedOperationException( "compare() not implemented for AnyType" );
	}

	@Override
	public int compare(Object x, Object y, SessionFactoryImplementor factory) {
		if ( x == null ) {
			// if y is also null, return that they are the same (no option for "UNKNOWN")
			// if y is not null, return that y is "greater"
			// (-1 because the result is from the perspective of the first arg: x)
			return y == null ? 0 : -1;
		}
		else if ( y == null ) {
			// x is not null, but y is, return that x is "greater"
			return 1;
		}

		// At this point we know both are non-null.
		final Object xId = extractIdentifier( x, factory );
		final Object yId = extractIdentifier( y, factory );

		return getIdentifierType().compare( xId, yId );
	}

	private Object extractIdentifier(Object entity, SessionFactoryImplementor factory) {
		final var concretePersister = guessEntityPersister( entity, factory );
		return concretePersister == null
				? null
				: concretePersister.getIdentifier( entity );
	}

	private EntityPersister guessEntityPersister(Object object, SessionFactoryImplementor factory) {
		// delegate to bestGuessEntityName: it does not eagerly initialize the proxy
		// (it reads the entity name from an uninitialized proxy) and, when no resolver
		// matches, falls back to the name of the unwrapped implementation
		final String entityName = factory.bestGuessEntityName( object );
		return entityName == null ? null : factory.getMappingMetamodel().getEntityDescriptor( entityName );
	}

	@Override
	public boolean isSame(Object x, Object y) throws HibernateException {
		return x == y;
	}

	@Override
	public boolean isEqual(@Nullable Object x, @Nullable Object y, @Nonnull SessionFactoryImplementor factory) {
		if ( x == y ) {
			return true;
		}
		if ( x == null || y == null ) {
			return false;
		}
		final var persister = guessEntityPersister( x, factory );
		if ( persister == null || persister != guessEntityPersister( y, factory ) ) {
			return false;
		}
		final var id = persister.getIdentifier( x );
		return id != null && identifierType.isEqual( id, persister.getIdentifier( y ), factory );
	}

	@Override
	public int getHashCode(@Nonnull Object value, @Nonnull SessionFactoryImplementor factory) {
		final var persister = guessEntityPersister( value, factory );
		final var id = persister == null ? null : persister.getIdentifier( value );
		return id == null
				? System.identityHashCode( value )
				: 31 * persister.getEntityName().hashCode() + identifierType.getHashCode( id, factory );
	}

	@Override
	public boolean isModified(Object old, Object current, boolean[] checkable, SharedSessionContractImplementor session)
			throws HibernateException {
		if ( current == null ) {
			return old != null;
		}
		else if ( old == null ) {
			return true;
		}
		else {
			final var holder = (ObjectTypeCacheEntry) old;
			final boolean[] idCheckable = new boolean[checkable.length - 1];
			System.arraycopy( checkable, 1, idCheckable, 0, idCheckable.length );
			return checkable[0] && !holder.entityName.equals( session.bestGuessEntityName( current ) )
				|| identifierType.isModified( holder.id, getIdentifier( current, session ), idCheckable, session );
		}
	}

	@Override
	public boolean[] toColumnNullness(Object value, MappingContext mapping) {
		final boolean[] result = new boolean[ getColumnSpan( mapping ) ];
		if ( value != null ) {
			Arrays.fill( result, true );
		}
		return result;
	}

	@Override
	public boolean isDirty(Object old, Object current, SharedSessionContractImplementor session)
			throws HibernateException {
		if ( isSame( old, current ) ) {
			return false;
		}
		final String oldEntityName =
				old == null ? null : session.bestGuessEntityName( old );
		final String currentEntityName =
				current == null ? null : session.bestGuessEntityName( current );

		if ( !Objects.equals( oldEntityName, currentEntityName ) ) {
			return true;
		}

		final Object oldId = old == null ? null : getIdentifier( oldEntityName, old, session );
		final Object newId = current == null ? null : getIdentifier( currentEntityName, current, session );

		return identifierType.isDirty( oldId, newId, session );
	}

	@Override
	public boolean isDirty(Object old, Object current, boolean[] checkable, SharedSessionContractImplementor session)
			throws HibernateException {
		if ( isSame( old, current ) ) {
			return false;
		}
		final String oldEntityName =
				old == null ? null : session.bestGuessEntityName( old );
		final String currentEntityName =
				current == null ? null : session.bestGuessEntityName( current );

		final Object oldId = old == null ? null : getIdentifier( oldEntityName, old, session );
		final Object newId = current == null ? null : getIdentifier( currentEntityName, current, session );

		return checkable[0] && !Objects.equals( oldEntityName, currentEntityName )
			|| identifierType.isDirty( oldId, newId, Arrays.copyOfRange( checkable, 1, checkable.length ),
				session );
	}

	@Override
	public int getColumnSpan(MappingContext session) {
		return 2;
	}

	@Override
	public void nullSafeSet(PreparedStatement st, Object value,	int index, SharedSessionContractImplementor session)
			throws HibernateException, SQLException {
		nullSafeSet( st, value, index, null, session );
	}

	@Override
	public void nullSafeSet(PreparedStatement st, Object value,	int index, boolean[] settable, SharedSessionContractImplementor session)
			throws HibernateException, SQLException {
		Object id;
		String entityName;
		if ( value == null ) {
			id = null;
			entityName = null;
		}
		else {
			entityName = session.bestGuessEntityName( value );
			id = getEntityIdentifierIfNotUnsaved( entityName, value, session );
		}

		// discriminatorType is assumed to be single-column type
		if ( settable == null || settable[0] ) {
			discriminatorType.nullSafeSet( st, entityName, index, session );
		}
		if ( settable == null ) {
			identifierType.nullSafeSet( st, id, index+1, session );
		}
		else {
			final boolean[] idSettable = new boolean[ settable.length-1 ];
			System.arraycopy( settable, 1, idSettable, 0, idSettable.length );
			identifierType.nullSafeSet( st, id, index+1, idSettable, session );
		}
	}

	@Override
	public String toLoggableString(Object value, SessionFactoryImplementor factory) throws HibernateException {
		//TODO: terrible implementation!
		if ( value == null ) {
			return "null";
		}

		if ( value == LazyPropertyInitializer.UNFETCHED_PROPERTY || !Hibernate.isInitialized( value ) ) {
			return "<uninitialized>";
		}

		final var persister = guessEntityPersister( value, factory );
		final var id = persister == null ? null : persister.getIdentifier( value );
		return infoString( persister, id, factory );
	}

	@Override
	public Object assemble(Serializable cached, SharedSessionContractImplementor session, Object owner) throws HibernateException {
		final ObjectTypeCacheEntry e = (ObjectTypeCacheEntry) cached;
		return e == null ? null : session.internalLoad( e.entityName, e.id, eager, false );
	}

	@Override
	public Serializable disassemble(Object value, SharedSessionContractImplementor session, Object owner) throws HibernateException {
		if ( value == null ) {
			return null;
		}
		else {
			return new ObjectTypeCacheEntry(
					session.bestGuessEntityName( value ),
					getEntityIdentifierIfNotUnsaved(
							session.bestGuessEntityName( value ),
							value,
							session
					)
			);
		}
	}

	@Override
	public Serializable disassemble(Object value, SessionFactoryImplementor sessionFactory) throws HibernateException {
		throw new UnsupportedOperationException( "AnyType not supported as part of cache key!" );
	}

	@Override
	public Object replace(Object original, Object target, SharedSessionContractImplementor session, Object owner, Map<Object, Object> copyCache)
			throws HibernateException {
		if ( original == null ) {
			return null;
		}
		else {
			final String entityName = session.bestGuessEntityName( original );
			final Object id = getEntityIdentifierIfNotUnsaved( entityName, original, session );
			return session.internalLoad( entityName, id, eager, false );
		}
	}

	// CompositeType implementation ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override
	public boolean isMethodOf(Method method) {
		return false;
	}

	private static final String[] PROPERTY_NAMES = new String[] { "class", "id" };

	@Override
	public String[] getPropertyNames() {
		return PROPERTY_NAMES;
	}

	@Override
	public int getPropertyIndex(String name) {
		if ( PROPERTY_NAMES[0].equals( name ) ) {
			return 0;
		}
		else if ( PROPERTY_NAMES[1].equals( name ) ) {
			return 1;
		}

		throw new PropertyNotFoundException( "Could not resolve attribute '" + name
				+ "' of any mapping (must be one of 'class', 'id')" );
	}

	@Override
	public Object getPropertyValue(Object component, int i, SharedSessionContractImplementor session) throws HibernateException {
		return i==0
				? session.bestGuessEntityName( component )
				: getIdentifier( component, session );
	}

	@Override
	public Object[] getPropertyValues(Object component, SharedSessionContractImplementor session) throws HibernateException {
		return new Object[] {
				session.bestGuessEntityName( component ),
				getIdentifier( component, session )
		};
	}

	private Object getIdentifier(String entityName, Object value, SharedSessionContractImplementor session) {
		try {
			return getEntityIdentifierIfNotUnsaved( entityName, value, session );
		}
		catch (TransientObjectException toe) {
			return null;
		}
	}

	private Object getIdentifier(Object value, SharedSessionContractImplementor session) throws HibernateException {
		return getIdentifier(
				session.bestGuessEntityName( value ),
				value,
				session
		);
	}

	@Override
	public void setPropertyValues(Object component, Object[] values) {
		throw new UnsupportedOperationException();
	}

	private static final boolean[] NULLABILITY = new boolean[] { false, false };

	@Override
	public boolean[] getPropertyNullability() {
		return NULLABILITY;
	}

	@Override
	public boolean hasNotNullProperty() {
		// both are non-nullable
		return true;
	}

	@Override
	public boolean hasNullProperty() {
		return false;
	}

	@Override
	public Type[] getSubtypes() {
		return new Type[] {discriminatorType, identifierType };
	}

	@Override
	public CascadeStyle getCascadeStyle(int i) {
		return CascadeStyles.NONE;
	}

	@Override
	public OnDeleteAction getOnDeleteAction(int index) {
		return OnDeleteAction.NO_ACTION;
	}

	@Override
	public FetchStyle getFetchStyle(int i) {
		return FetchStyle.SELECT;
	}


	// AssociationType implementation ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override
	public ForeignKeyDirection getForeignKeyDirection() {
		return ForeignKeyDirection.FROM_PARENT;
	}

	@Override
	public boolean useLHSPrimaryKey() {
		return false;
	}

	@Override
	public String getLHSPropertyName() {
		return null;
	}

	public boolean isReferenceToPrimaryKey() {
		return true;
	}

	@Override
	public String getRHSUniqueKeyPropertyName() {
		return null;
	}

	@Override
	public boolean isAlwaysDirtyChecked() {
		return false;
	}

	@Override
	public Joinable getAssociatedJoinable(SessionFactoryImplementor factory) {
		throw new UnsupportedOperationException("any types do not have a unique referenced persister");
	}

	@Override
	public String getAssociatedEntityName(SessionFactoryImplementor factory) {
		throw new UnsupportedOperationException("any types do not have a unique referenced persister");
	}

	/**
	 * Used to externalize discrimination per a given identifier.  For example, when writing to
	 * second level cache we write the discrimination resolved concrete type for each entity written.
	 */
	public static final class ObjectTypeCacheEntry implements Serializable {
		final String entityName;
		final Object id;

		public ObjectTypeCacheEntry(String entityName, Object id) {
			this.entityName = entityName;
			this.id = id;
		}

		public int hashCode() {
			return Objects.hash( entityName, id );
		}

		public boolean equals(Object object) {
			if ( object instanceof ObjectTypeCacheEntry objectTypeCacheEntry ) {
				return Objects.equals( objectTypeCacheEntry.entityName, entityName )
					&& Objects.equals( objectTypeCacheEntry.id, id );
			}
			return false;
		}

	}
}
