/** 「上一处 / 下一处」的次序。结果页、错题本、首页各自开一串，单题页沿着它走，不用来回退。 */
let ids = [], from = '';
const at = (id) => ids.findIndex((x) => String(x) === String(id));

module.exports = {
  start(list, source) { ids = list.slice(); from = source || ''; },
  /** 这处去掉了，前后接上 */
  drop(id) { ids = ids.filter((x) => String(x) !== String(id)); },
  /** 这道题在一串里的位置；不在串里就没有上一处下一处 */
  around(id) {
    const i = at(id), one = i < 0 || ids.length < 2;
    return { no: i + 1, all: ids.length, prev: one || i === 0 ? '' : ids[i - 1], next: one || i === ids.length - 1 ? '' : ids[i + 1], one, from };
  }
};
