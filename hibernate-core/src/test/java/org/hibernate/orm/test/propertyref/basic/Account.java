package org.hibernate.orm.test.propertyref.basic;

import jakarta.persistence.OneToOne;

/**
 * @author Gavin King
 */
public class Account {
	private String accountId;
	private Person user;
	private char type;
	/**
	 * @return Returns the user.
	 */
	@OneToOne // Overridden by the many-to-one in Person.orm.xml
	public Person getUser() {
		return user;
	}
	/**
	 * @param user The user to set.
	 */
	public void setUser(Person user) {
		this.user = user;
	}
	/**
	 * @return Returns the accountId.
	 */
	public String getAccountId() {
		return accountId;
	}
	/**
	 * @param accountId The accountId to set.
	 */
	public void setAccountId(String accountId) {
		this.accountId = accountId;
	}
	/**
	 * @return Returns the type.
	 */
	public char getType() {
		return type;
	}
	/**
	 * @param type The type to set.
	 */
	public void setType(char type) {
		this.type = type;
	}

}
