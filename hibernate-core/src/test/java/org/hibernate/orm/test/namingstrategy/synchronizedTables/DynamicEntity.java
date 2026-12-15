package org.hibernate.orm.test.namingstrategy.synchronizedTables;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.Synchronize;

/**
 * @author Steve Ebersole
 */
@Entity(name = "DynamicEntity")
@Synchronize( value = { "table_a", "`table_a`" } )
public class DynamicEntity {
	@Id
	public Integer id;
}
