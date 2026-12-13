import { handler } from '../lib/http.js';
import { revoke } from '../lib/relay.js';

export const POST = handler((deps, input, request) => {
  return revoke(deps, request.headers.get('authorization'));
});
