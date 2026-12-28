// Mirror CloseDigest.day: Shanghai weekday 20:00 through next day 07:59.
function digestDay(now) {
  const local = new Date(now.getTime() + 8 * 3600000)
  const hour = local.getUTCHours()
  if (hour >= 8 && hour < 20) return null
  if (hour < 8) local.setUTCDate(local.getUTCDate() - 1)
  return [0, 6].includes(local.getUTCDay()) ? null : local.toISOString().slice(0, 10)
}
module.exports = { digestDay }
