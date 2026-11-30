import assert from 'node:assert/strict'

export async function runContacts(base, users) {
  const resident = '/api/me/resident'
  const phone = '13800000124'
  const { senior, family, other, staff, seniorId, familyId, otherId } = users

  async function api(path, token, method = 'GET', body, expected = 200) {
    const response = await fetch(base + path, {
      method,
      headers: {
        ...(token ? { Authorization: 'Bearer ' + token } : {}),
        ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    })
    const envelope = await response.json()
    assert.equal(response.status, expected, method + ' ' + path + ' ' + (envelope.message || ''))
    assert.equal(envelope.success, expected < 300)
    return envelope.data
  }

  await api(resident, null, 'GET', undefined, 401)
  await api(resident, staff, 'GET', undefined, 403)
  const account = await api('/api/account/profile', senior)
  assert.equal(account.id, seniorId)
  const saved = await api(resident, senior, 'PUT', { name: '演示长辈', senior: true, building: '3', phone })
  assert.equal(saved.self.building, '3号楼')
  assert.equal(saved.self.phone, phone)

  for (const [token, id] of [[family, familyId], [other, otherId]]) {
    const pending = await api(resident + '/invite', token, 'POST', { account: account.username })
    const absent = await api(resident + '/invite', token, 'POST', { account: '不存在的联调账号' })
    const byPhone = await api(resident + '/invite', token, 'POST', { account: phone })
    assert.deepEqual(absent, pending)
    assert.deepEqual(byPhone, pending)
    assert.ok(!pending.sent.some(link => link.userId === seniorId))
    assert.ok(!pending.elders.some(link => link.userId === seniorId))
    assert.ok(!JSON.stringify(pending).includes(phone))
    const unknownLink = await api(resident + '/elders/99999999', token, 'DELETE')
    const pendingLink = await api(resident + '/elders/' + seniorId, token, 'DELETE')
    assert.deepEqual(unknownLink, pendingLink)
    const inbox = await api(resident, senior)
    assert.ok(inbox.family.some(link => link.userId === id && !link.confirmed))
    await api(resident + '/primary', senior, 'PUT', { userId: id }, 403)
    await api(resident + '/family/' + id, token, 'PUT', { confirmed: true }, 403)
    const approved = await api(resident + '/family/' + id, senior, 'PUT', { confirmed: true })
    assert.ok(approved.family.some(link => link.userId === id && link.confirmed))
    const nowLinked = await api(resident, token)
    assert.deepEqual(nowLinked.elders.find(link => link.userId === seniorId),
      { userId: seniorId, name: '演示长辈', senior: true, building: '3号楼' })
    assert.ok(!JSON.stringify(nowLinked).includes(phone))
  }

  const switched = await api(resident + '/primary', senior, 'PUT', { userId: otherId })
  assert.equal(switched.self.primaryFamilyId, otherId)
  const primary = await api(resident + '/primary', senior, 'PUT', { userId: familyId })
  assert.equal(primary.self.primaryFamilyId, familyId)
  assert.equal(primary.family.filter(link => link.confirmed).length, 2)
  return { phone, building: saved.self.building, seniorId, familyId, otherId }
}
