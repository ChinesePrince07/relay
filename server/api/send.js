import { handler } from '../lib/http.js';
import { send } from '../lib/relay.js';

export const POST = handler((deps, input, request) => {
  return send(deps, request.headers.get('authorization'), input);
});
