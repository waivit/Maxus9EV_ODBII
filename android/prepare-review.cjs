// Run from android/ before the optional paired Robolectric replay.
// Compile only the baseline classes that changed, under distinct test-only names.
const fs = require('node:fs')
const {execFileSync} = require('node:child_process')
const dir = 'app/build/reference'
fs.mkdirSync(dir, {recursive: true})
function source(file) {
  return execFileSync('git', ['show', '7754ef9:android/app/src/main/kotlin/app/maxus9/dash/'+file+'.kt'], {encoding:'utf8'})
}
function write(name, code) {
  fs.writeFileSync(dir+'/'+name+'.kt', code.replace(/\b(MainActivity|Bars|LiveReader|DashboardReview)\b/g, 'Baseline$1'))
}
for (const name of ['MainActivity', 'Bars']) write(name, source(name))
const style = source('DashboardStyle')
write('CellRange', 'package app.maxus9.dash\nimport android.content.Context\nimport android.graphics.*\nimport android.view.View\n'+
  style.slice(style.indexOf('internal class CellRange('), style.indexOf('/**\n * Fixed layout slot')))
const live = source('core/Live')
write('Live', 'package app.maxus9.dash.core\n'+live.slice(live.indexOf('class LiveReader('),live.indexOf('/**\n * The charge')))
const review = fs.readFileSync('app/src/review/kotlin/app/maxus9/dash/DashboardReview.kt','utf8')
write('Review', review.replace('val dir = File(checkNotNull(System.getProperty("review.dir")))', 'val dir = File(checkNotNull(System.getProperty("review.dir")), "reference")'))

