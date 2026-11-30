function staffLogin(reason) {
  return { name: 'StaffLogin', query: reason ? { reason } : {} }
}

export function createStaffGuard({ getToken, getProfile }) {
  return async to => {
    if (!to.meta.staff) return true

    const accessToken = getToken()
    if (!accessToken) return staffLogin()
    try {
      const profile = await getProfile(accessToken)
      if (getToken() !== accessToken) return staffLogin('changed')
      if (profile?.role === 'admin') return true
      return staffLogin(profile?.role === 'user' ? 'role' : 'unavailable')
    } catch (error) {
      if (getToken() !== accessToken) return staffLogin('changed')
      if (error.status === 401) return staffLogin('expired')
      if (error.status === 403) return staffLogin('role')
      return staffLogin('unavailable')
    }
  }
}
